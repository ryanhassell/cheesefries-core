package org.realisticworldgen.planet;

import java.io.*;
import java.util.*;

/** R440. Volcanoes as terrain, sited by the plates.
 *
 *  Before this the planet's volcanism was a belt: TectonicLandforms raised noise blobs along every arc (a "hot mountain"),
 *  Geology painted a province, and the obsidian flows, lava tubes, fumaroles and hot springs were each sited from that
 *  heat with no volcano to belong to. Here the edifices are built, each where the plate model says magma reaches the
 *  surface and nowhere else:
 *  <ul>
 *  <li>ARC STRATOVOLCANOES on the overriding plate of every convergent boundary with ocean floor going down, on the high
 *      half of the arc's RANGE ({@link ArcRanges}: the plate system's own uplift, scaled from the foot of each stretch of
 *      arc to its crest, share .48 to .64 and up), for ocean under continent and for the island arc the potential already
 *      raises for ocean under ocean. Spaced along the arc by their own size -- separate cones with lowland between them,
 *      never a wall -- and broken into segments where a slow field says the slab runs flat and nothing erupts, as it
 *      does under Peru.</li>
 *  <li>CALDERAS where an arc's largest edifice stands on thick continental crust, whose melt is the most silicic: the
 *      summit collapsed into its emptied chamber, a steep ring wall round a flat floor that holds a lake in wet country,
 *      sometimes with a cone grown back in it, or a resurgent dome in dry.</li>
 *  <li>SHIELD VOLCANOES over every hotspot the plates carry (PlateSystem's chains): broad and gentle, the edifice over
 *      the plume tallest and freshest, each one downstream older, more gullied and lower, the last ones drowned under a
 *      reef or a flat-topped seamount.</li>
 *  <li>LAVA PLAINS and FISSURE ROWS along the young continental rifts (Afar, the Main Ethiopian Rift): a lava plain and
 *      spatter ramparts along a fissure; and PARASITIC cones on the flanks of the big edifices.</li>
 *  </ul>
 *  Every edifice's size, height, slope, crater, erosion and summit come from the model: the convergence rate, the crust
 *  thickness (silica), the room under the terrain ceiling, the hotspot age, the climate's rain, and slow fields along the
 *  arc -- never a jitter.
 *
 *  THE EDIFICE IS TERRAIN. Its smooth BODY (no crater, no gullies) is added into the coarse height before erosion,
 *  breaching, lakes and drainage, so every stage after it sees the mountain: rivers rise on the flanks and run off
 *  radially, a cone dams the valleys it stands in, and the coarse erosion cuts it. The sampler then adds what the grid
 *  cannot hold -- the summit, the crater, the flank gullies, the lava lobes -- as the exact edifice less the interpolated
 *  body, which is continuous by construction, and damps the regional relief under the edifice so a volcano's flank is its
 *  own surface and not a fold belt with a cone drawn over it. The records are written into the snapshot, because the
 *  siting read the coarse height before the body was added and a reload cannot see that height again.
 *
 *  THE FORM, and none of it is a circle (R168): the outline, contours and crater rim are drawn at a position displaced by
 *  a smooth field of a fifth of the radius, the cone is elongated along a bearing of its own, a crater's radius varies
 *  with position at two scales, a caldera's wall is scalloped, gullies are the zero lines of noise read round the cone
 *  and along it (so they wander, join and branch), and every lava lobe has its own wandering course and lobed front. */
public final class Volcanoes {
    public record FissureVent(int edifice,double x,double z,double bearing,double radius,double crater,double youth) {}
    public record FissureRow(long id,int fieldGroup,int face,List<FissureVent> vents) {}
    /** VO-15 appended DOME (a lava dome standing on its own or on a flank) and MAAR (a tuff ring round an explosion crater) at the
     *  END, so the ordinals the records persist stay what they were. */
    public enum Kind {STRATO,CALDERA,SHIELD,CINDER,FIELD,DOME,MAAR}
    public enum Setting {ARC,ISLAND_ARC,HOTSPOT,RIFT,FLANK}
    /** Summit forms. OPEN: a crater. DOME: a lava dome plugging it. BREACHED: a sector collapse opening it down one side.
     *  LAKE_CONE: a caldera's cone grown back in its lake. RESURGENT: a caldera floor pushed up into a dome. PIT: a shield's
     *  pit crater. LAVA_LAKE: the same with molten rock standing in it. NONE: worn away. */
    public static final int OPEN=0,DOME=1,BREACHED=2,LAKE_CONE=3,RESURGENT=4,PIT=5,LAVA_LAKE=6,NONE=7;
    /** VC-1. Where a continental arc's cones stand inland of the trench, in boundary units: the MEDIAN distance from the bisector
     *  of the cones placed on the arc range's crest. Measured by VolcanoArcCensus (SMALL and MEDIUM, seeds 847 and 12345, 77
     *  continental cones pooled, with this constant at .6, share .56): median .622, quartiles .54 and .73; at share .62 the median is .72
     *  (qa/volcanoes/arcs-chambers/vc1/census-after.txt). It was expected near .9 (PlateSystem's uplift crest at side .42); the
     *  blended edge weights put the real crest nearer .6. TectonicLandforms centres the arc massif swell here, so the 22 m
     *  of intrusions adds to the range the cones stand on instead of rising 1.7 units behind it (the old front was 2.3). */
    public static final double ARC_CREST=.65;
    /** VC-1. The share of the arc range (0 at the foot, 1 at the crest) a candidate must reach: the threshold wanders .54 to .70 about the card's .62
     *  along strike, so the chain neither sits on one contour line nor walls the crest. */
    static final double CREST_SHARE=.62,CREST_WANDER=.08;
    /** VC-1 fixer. The base of the spacing between two arc cones, in the larger radius (was 1.0). The crest is one thin line, so the cones the
     *  stricter share leaves crowd each other out; .65 restores the land footprint VolcanoSizeTests holds (MEDIUM 847: 6.3% at 1.0, 8.2% at .65). */
    static final double ARC_GAP=.65;
    /** How far apart, in the larger radius, two edifices of one hotspot chain must stand to be two volcanoes. */
    static final double CHAIN_DISTINCT=.9;
    /** Crust age under which a divergent boundary is still erupting: Geology's own young-rift bar. */
    static final double RIFT_AGE=.48;
    /** Convergence under which a margin is too slow to melt its slab. */
    static final double MIN_ACTIVITY=.14;
    /** How far past its radius each kind's form reaches, as a share of the radius: a stratovolcano's ash and lahar apron
     *  runs out beyond the cone's foot. */
    static final double STRATO_REACH=1.3,SHIELD_REACH=1.22,CINDER_REACH=1.25,FIELD_REACH=2.1,DOME_REACH=1.0,MAAR_REACH=1.0;
    /** The outline's displacement, as a share of the radius. Enough that no contour is a circle; not so much that the cone
     *  loses its silhouette: at .17 the apex wandered two hundred metres off the centre and one flank was squeezed to a third
     *  of the other. The valleys, flows, breaches and flank cones carry the rest. */
    static double warp(Kind kind) {return switch(kind) {case STRATO,CALDERA->.075;case SHIELD->.10;case CINDER->.09;case FIELD->.22;case DOME->.08;case MAAR->.06;};}
    /** The edifice silica from which a volcano's melt is evolved enough to be andesite, dacite and rhyolite rather than basalt:
     *  its rock is the ash-and-andesite column, its lava lobes are blocky, and a young one erupts obsidian. A caldera is
     *  silicic whatever its number, since only an evolved chamber empties explosively enough to collapse. */
    public static final double SILICIC=.28;
    /** The rock a cell is made of: silicic where its edifice's lava is, and for a lava dome standing on its own where its own
     *  silica reaches the bar (a dome is andesite, dacite or rhyolite pile, never the basalt a lone cone's cell would be). */
    private static boolean rockSilicic(Edifice e) {return silicic(e)||e.kind()==Kind.DOME&&e.silica()>=SILICIC;}
    /** Whether an edifice's lava is silicic ({@link #SILICIC}). */
    public static boolean silicic(Edifice e) {return e.kind()==Kind.CALDERA||e.kind()==Kind.STRATO&&e.silica()>=SILICIC;}
    /** Square kilometres of land a small planet ({@link PlateSystem#areaShare} under 1) keeps for each major edifice
     *  (stratovolcano, caldera or shield), as MEDIUM, WRAPPED and CUBE come out on their own (26 to 29 majors per 1000 km2
     *  of land). A volcano is a landmark a player travels to; SMALL's arcs, spaced by the size of the cones and not of the
     *  planet, stood one on every 12 km2 of its land. */
    static final double LAND_PER_MAJOR=10;

    public enum SizeClass {
        SMALL,MEDIUM,BIG;
        /** Share of the edifices that are small, and that are medium; the rest (a tenth) are big. */
        public static final double SMALL_SHARE=.55,MEDIUM_SHARE=.35,BIG_SHARE=1-SMALL_SHARE-MEDIUM_SHARE;
        /** The class of the edifice that carries this seed. A pure function of the seed. */
        public static SizeClass of(long seed) {
            double u=Noise.unit(seed^0x5123C1A55L);
            return u<SMALL_SHARE?SMALL:u<SMALL_SHARE+MEDIUM_SHARE?MEDIUM:BIG;
        }
        /** A radius in blocks inside this class's range for the kind, at {@code u} in 0 to 1. */
        double radius(double[][] ranges,double u) {double[] r=ranges[ordinal()];return r[0]+(r[1]-r[0])*u;}
    }

    public static final double[][] STRATO_RADIUS={{352,440},{440,520},{560,648}},SHIELD_RADIUS={{195,500},{500,850},{900,1080}},
            CONE_RADIUS={{30,48},{48,70},{70,85}};
    /** VO-15 (2.17.2, the same in every option). Per size class (small, medium, big): a lava dome's plan radius and height; a
     *  maar's CRATER radius, tuff ring height over the old ground, and crater floor depth under it. A maar's edifice radius is the
     *  ring's outer foot, a little over two crater radii. */
    public static final double[][] DOME_RADIUS={{50,75},{75,105},{105,135}},DOME_HEIGHT={{25,35},{35,50},{50,65}},
            MAAR_CRATER={{15,25},{25,35},{35,45}},MAAR_RING={{4,6},{6,9},{9,12}},MAAR_DEPTH={{10,16},{16,26},{26,40}};
    /** Share of a dome's radius at which its steep pile ends and the scree skirt runs on to the foot. */
    static final double DOME_CORE=.8;
    /** The silica from which a dome is rhyolite: it wears obsidian spines, and no other dome does. */
    public static final double RHYOLITE=.7;
    /** A maar holds a lake in country wetter than this (2.10). */
    public static final double MAAR_WET=.45;
    /** A stratovolcano that becomes a caldera must be at least the first and is cut back to the second (outer radius, blocks). */
    public static final double[] CALDERA_RADIUS={406,502};
    /** Stratovolcano height over plan radius: the cone is steeper for its width than it was, which is what reads as a
     *  volcano at this size: .30 plus a little for silicic (viscous, steeper) and young magma. */
    public static final double[] STRATO_SLOPE={.29,.36};
    /** The height of every kind, as a share of what it was (the pick's {@code sqrt(.5)}). */
    static final double HEIGHT_SHARE=Math.sqrt(.5);
    /** The largest plan radius of any kind (a rift lava field's length is the longest), what the siting's neighbour search
     *  must reach to see every edifice that could stand close. */
    static final double LARGEST_RADIUS=1300;
    /** A rift lava field is at most this long on any preset (the pick's field is 150 to 248 across at half the width; it does not
     *  grow with the planet past the MEDIUM size). */
    static final double FIELD_LENGTH_MAX=500;
    /** Metres a summit keeps under the terrain ceiling. */
    static final double HEADROOM=40;
    /** Subsamples a side over which a coarse cell's body is averaged. */
    static final int SUPERSAMPLE=4;
    private static final long SALT=0x5EA7_7011_CA5EL;

    /** One edifice. {@code x, z} is the centre in blocks, {@code radius} the plan radius of its foot along its long axis,
     *  {@code height} its rise over the ground it stands on, {@code base} that ground's coarse height at siting;
     *  {@code profile} the flank exponent (steeper summits the higher it is), {@code elongation} the short axis over the
     *  long, {@code bearing} the long axis; {@code crater} and {@code craterDepth} the summit crater's (or caldera's) radius
     *  and depth, {@code summit} its form and {@code breachBearing} the way a breach opens; {@code silica} 0 basaltic to 1
     *  rhyolitic, {@code youth} 0 long extinct to 1 erupting, {@code erosion} how deeply the flanks are cut; {@code lake}
     *  whether the crater holds water; {@code group} the arc, chain or field it belongs to, {@code order} its place in a
     *  hotspot chain (0 over the plume) or its parent's id for a flank cone; {@code fromBoundary} blocks from the plate
     *  boundary that made it (or the plume, for a shield). */
    public record Edifice(int id,Kind kind,Setting setting,int face,double x,double z,double radius,double height,double base,
                          double profile,double elongation,double bearing,double crater,double craterDepth,int summit,
                          double breachBearing,double silica,double youth,double erosion,boolean lake,int group,int order,
                          double fromBoundary,long seed) {
        /** Whether this edifice REPLACES the ground under it (and damps the regional relief) or stands on it. */
        public boolean major() {return kind==Kind.STRATO||kind==Kind.CALDERA||kind==Kind.SHIELD;}
        public double reachShare() {
            return switch(kind) {case STRATO,CALDERA->STRATO_REACH;case SHIELD->SHIELD_REACH;case CINDER->CINDER_REACH;case FIELD->FIELD_REACH;case DOME->DOME_REACH;case MAAR->MAAR_REACH;};
        }
        /** The furthest from the centre any of it stands, in blocks (a cinder cone's breach flow included), with the most the
         *  outline's displacement can carry it: the form is drawn at a displaced position, and a cut-off measured without
         *  it clipped a stratovolcano's apron a tenth of a radius early, a step of most of a metre. */
        public double reach() {return radius*((kind==Kind.CINDER&&summit==BREACHED?3.4:reachShare())+2.1*warp(kind));}
    }

    private final PlanetGrid grid;
    private final long seed;
    private final List<Edifice> edifices;
    private final Shape[] shapes;
    /** Test hook (VO-16b): an edifice's shape, to evaluate its height with and without the levee lip. */
    Shape shapeOf(Edifice e) {return shapes[e.id()];}
    /** Per coarse cell, an index into {@link #lists} plus one of the edifices reaching it, or 0: the sampler's fast path. */
    private final int[] cover;
    private final int[][] lists;
    /** Per cell, the body averaged over the cell (metres) and the regional damping at the cell centre. */
    private final float[] body,damping;
    /** Per cell: 0, or 1 for silicic edifice rock, 2 for basaltic. */
    private final byte[] rock;
    private final String census;

    Volcanoes(PlanetGrid grid,long seed,List<Edifice> edifices,String census) {
        this.grid=grid;this.seed=seed;this.edifices=List.copyOf(edifices);this.census=census;
        shapes=new Shape[edifices.size()];
        for(int i=0;i<shapes.length;i++) shapes[i]=new Shape(edifices.get(i));
        int count=grid.count;cover=new int[count];body=new float[count];damping=new float[count];rock=new byte[count];
        double cw=grid.config.cellWidth();
        var building=new HashMap<Integer,List<Integer>>();
        for(var e:edifices) {
            // Cubic interpolation reads two cells past the one a column is in, so the body a cell holds is felt that far off.
            int reach=(int)Math.ceil(e.reach()/cw)+3;
            int cell=grid.cellAt(e.x(),e.z());int face=grid.face(cell),cx=grid.x(cell),cz=grid.z(cell);
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
                int at=grid.index(face,cx+dx,cz+dz);
                building.computeIfAbsent(at,k->new ArrayList<>()).add(e.id());
            }
        }
        var unique=new HashMap<List<Integer>,Integer>();var table=new ArrayList<int[]>();
        for(var entry:building.entrySet()) {
            var ids=entry.getValue();ids.sort(null);
            var dedup=new ArrayList<Integer>();for(int id:ids) if(dedup.isEmpty()||dedup.getLast()!=id) dedup.add(id);
            Integer index=unique.get(dedup);
            if(index==null) {index=table.size();unique.put(dedup,index);table.add(dedup.stream().mapToInt(Integer::intValue).toArray());}
            cover[entry.getKey()]=index+1;
        }
        lists=table.toArray(new int[0][]);
        // The body a cell carries is the mean over the cell, not the value at its centre: a cinder cone smaller than a
        // VERY_LARGE cell would otherwise lift the whole cell by its summit height or miss it entirely, and drainage would
        // route round a hill that is not there.
        var sample=new double[4];
        for(int cell=0;cell<count;cell++) {
            if(cover[cell]==0) continue;
            int[] ids=lists[cover[cell]-1];int face=grid.face(cell);
            double sum=0;
            for(int j=0;j<SUPERSAMPLE;j++) for(int i=0;i<SUPERSAMPLE;i++) {
                double[] b=grid.block(face,grid.x(cell)-.5+(i+.5)/SUPERSAMPLE,grid.z(cell)-.5+(j+.5)/SUPERSAMPLE);
                evaluate(ids,b[0],b[1],sample,false);sum+=sample[1];
            }
            body[cell]=(float)(sum/(SUPERSAMPLE*SUPERSAMPLE));
            double[] c=grid.block(face,grid.x(cell),grid.z(cell));
            evaluate(ids,c[0],c[1],sample,false);
            damping[cell]=(float)sample[2];
            // The edifice's own rock: where it stands more than a few metres, or the damping says it is the edifice.
            // A cinder cone on a silicic volcano's flank stands on that volcano's pile, so the rock is the major edifice's.
            // A lava field's sheets are a few metres thick and lava all the same.
            var place=place(c[0],c[1]);
            if(place!=null&&(place.above()>6||sample[2]>.5||place.part()==Part.FIELD)) {
                var owner=major(ids,c[0],c[1]);
                rock[cell]=(byte)(rockSilicic(owner==null?place.edifice():owner)?1:2);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------
    // Queries.

    public List<Edifice> edifices() {return edifices;}
    /** Exact curved eruptive rows reconstructed from their persisted spatter vents. */
    public List<FissureRow> fissureRows() {
        record Key(int group,int row) {}
        var grouped=new TreeMap<Key,List<Edifice>>(Comparator.comparingInt(Key::group).thenComparingInt(Key::row));
        for(var e:edifices)if(e.kind()==Kind.CINDER&&e.setting()==Setting.RIFT&&e.order()<=-2)
            grouped.computeIfAbsent(new Key(e.group(),-2-e.order()),k->new ArrayList<>()).add(e);
        var out=new ArrayList<FissureRow>();
        for(var entry:grouped.entrySet()) {
            var es=entry.getValue();es.sort(Comparator.comparingInt(Edifice::id));if(es.size()<2)continue;
            var vents=es.stream().map(e->new FissureVent(e.id(),e.x(),e.z(),e.bearing(),e.radius(),e.crater(),e.youth())).toList();
            var first=es.getFirst();long id=Noise.mix(first.seed()^((long)entry.getKey().group()<<32)^entry.getKey().row());
            out.add(new FissureRow(id,entry.getKey().group(),first.face(),vents));
        }
        return List.copyOf(out);
    }
    public String census() {return census;}
    /** VO-14. How many major edifices' discs (radius times the kind's reach) cover a point: the mean of this over the land is
     *  the discs' summed area over the land's, the footprint share the size pick is measured by (19 to 22 % before it). */
    public int discsAt(double x,double z) {
        int n=0;
        for(var e:edifices) if(e.major()&&Math.hypot(e.x()-x,e.z()-z)<e.radius()*e.reachShare()) n++;
        return n;
    }
    private volatile AshBeds ashBeds;
    /** VX-7. The regional ash fall over a block column (see {@link AshBeds}), or null where no stratovolcano or caldera's fallout reaches it: the
     *  column is far from every cone's own ground, or past the far edge. The generator asks only for steep dry faces. */
    public AshBeds.Fall ashFall(double bx,double bz) {
        var a=ashBeds;
        if(a==null) {a=new AshBeds(edifices,grid.config.seaLevel());ashBeds=a;}
        return a.fall(grid.face(grid.cellAt(bx,bz)),bx,bz);
    }
    /** Whether any edifice's form (or the interpolation of its body) reaches this coarse cell: the sampler's fast path. */
    public boolean reaches(int cell) {return cover[cell]!=0;}
    /** The coarse body, metres per cell, as the coarse height holds it. */
    public float[] body() {return body;}
    /** How much of the regional relief the edifice replaces at a cell centre, 0 to 1. */
    public double damping(int cell) {return damping[cell];}
    /** 0, or the edifice rock a cell is made of: 1 silicic (the ash-and-andesite column), 2 basaltic (the lava pile). */
    public int rock(int cell) {return rock[cell];}

    /** The edifice surface at a block column: {E, body, damping, sheet, cover}. E is the full form of the cones and shields in
     *  metres over the ground they stand on, body the smooth part the coarse field holds, damping the share of the regional
     *  relief they replace; sheet and cover are a lava field's: the thickness its plain floods the regional relief to over
     *  the coarse ground, and how much of the column it covers (the sampler raises the ground to the sheet where it is
     *  lower, by at most {@link #FIELD_FILL}, so a hill stands through it as a kipuka and a hollow is filled flat). */
    public double[] at(int cell,double bx,double bz) {
        double[] out=new double[5];
        if(cover[cell]==0) return out;
        evaluate(lists[cover[cell]-1],bx,bz,out,true);
        return out;
    }
    /** Metres of the edifice's own form over the ground, the regional damping, or the share of a lava field's sheet over a
     *  column, at or past which the ground there is the volcano's rather than the country's (see {@link #holds}). Three
     *  metres is the front of a flow sheet and the foot of the smallest cinder cone; the damping and the cover carry the
     *  flat ground the edifice made -- a caldera's floor, a lava plain -- which stands no higher than what it buried. */
    static final double HELD_RELIEF=3,HELD_DAMPING=.5,HELD_COVER=.5;
    /** R418/R440. Whether the fine erosion must hold this column at the form the volcano gave it.
     *  <p>NOT the whole edifice. Holding all of one made a volcano the only thing in the world the water had never
     *  touched: a caldera stood on a billiard-smooth dome with a clean collar punched in the top of it, its contours
     *  nested circles, and it read as a shape stamped on the ground rather than a mountain -- which is the fault the
     *  valleys and the sand sea were rejected for. So only what the erosion CANNOT reproduce is held, and everything
     *  else on a volcano is cut by the same water that cuts the country at its foot:
     *  <ul>
     *  <li>THE CLOSED HOLLOW a collapse or an explosion left -- a crater, a caldera's floor and the inner wall standing
     *      over it, a shield's pit. The erosion's last pass fills every closed hollow as sediment fills one, so unheld
     *      these would come out flat, and its threshold would creep the wall in over the floor.
     *  <li>A CINDER CONE, whose whole form is thirty or fifty metres across a few hundred: the erosion's cells are eight
     *      blocks and would smear it rather than cut it.
     *  <li>A LAVA FIELD'S SHEET, a flood surface poured over the country last week by the world's clock.
     *  <li>A YOUNG SHIELD'S WHOLE FLANK ({@link LavaTubes#SHIELD_YOUTH}, the same bar that says it is still erupting).
     *      Fresh basalt is so open that rain SINKS rather than runs: Mauna Loa and Kilauea carry no valleys at all,
     *      and the water comes out at the coast. It is the OLD shields down the chain, whose rock has weathered shut,
     *      that are canyoned -- Kauai's Waimea, five million years on -- and those this frees like anything else.
     *      Eroding a young shield also cut gullies its lava tubes then ran down instead of splitting, which cost
     *      SMALL its one branching network (LavaTubeTests).
     *  </ul>
     *  A stratovolcano's and a caldera's upper cone, flanks, lava lobes and apron are all FREE: ash, tuff and lahar are
     *  what gully famously, the barrancos drawn into the form are the deep radial valleys an old wet cone has, and the
     *  fine erosion now cuts the rest of the dissection into them and sheds talus onto the apron. Off every edifice,
     *  and over the country the apron thins onto, this was and stays false. */
    public boolean holds(int cell,double bx,double bz) {
        if(cover[cell]==0) return false;
        double[] a=at(cell,bx,bz);
        // A lava field's own sheet, whatever part of whatever edifice stands over it.
        if(a[4]>=HELD_COVER) return true;
        // A form cut BELOW the ground (a maar's crater) is held as the crater of any edifice is: the erosion would fill the hollow.
        if(!(a[0]>=HELD_RELIEF||a[0]<=-HELD_RELIEF||a[2]>=HELD_DAMPING)) return false;
        var p=place(bx,bz);
        if(p==null) return false;
        if(p.edifice().kind()==Kind.SHIELD&&p.edifice().youth()>=LavaTubes.SHIELD_YOUTH) return true;
        return switch(p.part()) {
            case CRATER,CALDERA_FLOOR,CALDERA_WALL,CONE,FIELD -> true;
            case SUMMIT,FLANK,APRON,LOBE -> false;
        };
    }
    /** A crater or caldera lake: its level, the crater's centre in blocks, and per bearing the radius of the rim's crest. */
    public record Lake(double level,double floor,double cx,double cz,float[] crest) {
        public double crest(double theta) {
            double f=(theta/(2*Math.PI)+1)%1*crest.length;int i=(int)Math.floor(f)%crest.length;double t=f-Math.floor(f);
            return crest[i]+(crest[(i+1)%crest.length]-crest[i])*t;
        }
        /** Whether a block column is inside the basin: within the rim's crest on its own bearing. */
        public boolean inside(double bx,double bz) {
            double dx=bx-cx,dz=bz-cz;return Math.hypot(dx,dz)<crest(Math.atan2(dz,dx));
        }
    }
    /** Bearings a crater's rim is read on, and the step along each in blocks. */
    static final int LAKE_RAYS=96;static final double LAKE_STEP=2;
    /** Metres a crater lake stands under the lowest point of its rim, so it has no outlet. */
    static final double LAKE_FREEBOARD=2.5;
    // ---- VO-18 (design 2.4): summits ----
    /** The youth a shield's pit (order 0 of a hotspot chain) must have to hold a lava lake, and a stratovolcano's, and the share of the
     *  young stratovolcanoes that do (one in six). */
    public static final double LAVA_LAKE_YOUTH_SHIELD=.9,LAVA_LAKE_YOUTH_STRATO=.85,LAVA_LAKE_SHARE_STRATO=1./6;
    /** An open crater holds an acid lake at a youth from {@code ACID_YOUTH[0]} to {@code ACID_YOUTH[1]} where the country is wetter than {@link #ACID_WET}. */
    public static final double[] ACID_YOUTH={.45,.85};public static final double ACID_WET=.5;
    /** A lava pool is {@code POOL_DIAMETER} blocks across (6 to 20); its level stands a block under the lowest ground on a ring round it that varies by
     *  at most {@link #POOL_FLAT} blocks. */
    public static final double[] POOL_DIAMETER={6,20};public static final double POOL_FLAT=6;
    /** Blocks of lava in a pool (2 or 3, hashed per edifice): the basin floor stands that far under the level, so a pool is 3 to 4 blocks under the crater floor. */
    public static int POOL_THICKNESS(long seed) {return 2+(int)Math.floor(2*Noise.unit(seed^0x701L));}
    /** The rim lip of cinder is {@code LIP_MIN} to {@code LIP_MAX} blocks to each side of the rim crest. */
    public static final double LIP_MIN=1,LIP_MAX=2;
    /** A terrace bench is 3 to 6 blocks wide; a wall narrower than the two benches and three scarps it needs falls smooth. */
    public static final double[] TERRACE_BENCH={3,6};public static final double TERRACE_MIN_WALL=12;
    /** Whether a crater holds an acid lake: a stratovolcano's open crater with a lake (the caldera lakes keep the caldera biome). */
    public boolean acid(Edifice e) {return e.kind()==Kind.STRATO&&e.lake();}
    /** The acid lake's biome claim: a column of an acid crater (within its rim). */
    public boolean acidCrater(double bx,double bz) {
        var p=place(bx,bz);
        return p!=null&&p.part()==Part.CRATER&&acid(p.edifice());
    }
    /** The shore of an acid lake at a column: inside the rim crest, dry, and no more than three and a half blocks over the water. {@code h} is the
     *  column's top. Sulfur crusts the shore (vanilla sulfur, patchy). */
    public boolean acidShore(int cell,double bx,double bz,double h,java.util.function.DoubleBinaryOperator ground) {
        if(cover[cell]==0) return false;
        for(int id:lists[cover[cell]-1]) {
            var e=edifices.get(id);
            if(!acid(e)) continue;
            double bound=e.crater()*1.5+.12*e.radius()+24;
            if(sq(bx-e.x())+sq(bz-e.z())>bound*bound) continue;
            var lake=shapes[id].lake(ground);
            if(lake==null||h<lake.level()||h>=lake.level()+3.5||!lake.inside(bx,bz)) continue;
            double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
            return Noise.value(e.seed()^0x5B1L,rx/9,.4,rz/9)>-.35;
        }
        return false;
    }
    /** The crater-lake water at a column: the lake's level where the column is in a lake basin and under its level,
     *  else NaN. {@code ground} is the finished ground with no crater lake in it, which the level is read from on first
     *  touch. */
    public double lakeWater(int cell,double bx,double bz,double h,java.util.function.DoubleBinaryOperator ground) {
        if(cover[cell]==0) return Double.NaN;
        for(int id:lists[cover[cell]-1]) {
            var e=edifices.get(id);
            if(!e.lake()) continue;
            double bound=e.crater()*1.5+.12*e.radius()+24;
            if(sq(bx-e.x())+sq(bz-e.z())>bound*bound) continue;
            var lake=shapes[id].lake(ground);
            if(lake==null||h>=lake.level()) continue;
            if(lake.inside(bx,bz)) return lake.level();
        }
        return Double.NaN;
    }
    /** The lake an edifice's crater holds, or null: for reports and for the locator. */
    public Lake lake(Edifice e,java.util.function.DoubleBinaryOperator ground) {return e.lake()?shapes[e.id()].lake(ground):null;}
    /** The molten lake a youngest shield's pit holds ({@link #LAVA_LAKE}), or null: read exactly as a crater lake is, so it
     *  stands under the lowest point of the pit's rim and is held in by it. */
    public Lake lavaLake(Edifice e,java.util.function.DoubleBinaryOperator ground) {return e.summit()==LAVA_LAKE?shapes[e.id()].pool(ground):null;}
    /** R472. Every crater's and pit's lake level, read at once on the world-creation pool rather than by whichever chunk
     *  first touches a crater: each is the same pure function of the finished ground, so whoever reads it reads the same
     *  level. Counted by the loading screen as a landform of its own ({@link #lakesWarm}). */
    public void warmLakes(java.util.function.DoubleBinaryOperator ground) {
        edifices.parallelStream().forEach(e->{if(e.lake()) shapes[e.id()].lake(ground);else if(e.summit()==LAVA_LAKE) shapes[e.id()].pool(ground);});
        lakesWarm=true;
    }
    private volatile boolean lakesWarm;
    /** Whether {@link #warmLakes} has finished, for the loading screen's count. */
    public boolean lakesWarm() {return lakesWarm;}
    /** The lava lake's level at a column, where the column is in its basin, else NaN: the surface pass fills the pit to it. */
    public double lavaLevel(int cell,double bx,double bz,java.util.function.DoubleBinaryOperator ground) {
        if(cover[cell]==0) return Double.NaN;
        for(int id:lists[cover[cell]-1]) {
            var e=edifices.get(id);
            if(e.summit()!=LAVA_LAKE) continue;
            double bound=e.crater()*1.5+.12*e.radius()+24;
            if(sq(bx-e.x())+sq(bz-e.z())>bound*bound) continue;
            var lake=shapes[id].pool(ground);
            if(lake!=null&&lake.inside(bx,bz)) return lake.level();
        }
        return Double.NaN;
    }
    /** VO-18. The pool's level at a column of the shore band, three blocks wide round the pool's crest, else NaN: the surface pass raises the band to the
     *  level so the pool is held in a closed rock basin and vanilla spread finds no free cell. */
    public double lavaShore(int cell,double bx,double bz,java.util.function.DoubleBinaryOperator ground) {
        if(cover[cell]==0) return Double.NaN;
        for(int id:lists[cover[cell]-1]) {
            var e=edifices.get(id);
            if(e.summit()!=LAVA_LAKE) continue;
            double bound=e.crater()*1.5+.12*e.radius()+24;
            if(sq(bx-e.x())+sq(bz-e.z())>bound*bound) continue;
            var lake=shapes[id].pool(ground);
            if(lake==null||lake.inside(bx,bz)) continue;
            double dx=bx-lake.cx(),dz=bz-lake.cz();
            if(Math.hypot(dx,dz)<lake.crest(Math.atan2(dz,dx))+POOL_SHORE) return lake.level();
        }
        return Double.NaN;
    }
    /** VO-18. The floor of the lava pool at a column inside it ({@link #POOL_THICKNESS} blocks under its level), else NaN: the surface pass digs the basin to it. */
    public double lavaFloor(int cell,double bx,double bz,java.util.function.DoubleBinaryOperator ground) {
        double level=lavaLevel(cell,bx,bz,ground);
        if(Double.isNaN(level)) return level;
        for(int id:lists[cover[cell]-1]) {
            var e=edifices.get(id);
            if(e.summit()==LAVA_LAKE&&sq(bx-e.x())+sq(bz-e.z())<=sq(e.crater()*1.5+.12*e.radius()+24)) return level-POOL_THICKNESS(e.seed());
        }
        return Double.NaN;
    }
    /** Width of the band round a lava pool that is raised to its level. */
    public static final double POOL_SHORE=3;

    /** Where an edifice's crater (or caldera, or summit) really is, in blocks: the outline is drawn at a displaced position,
     *  and the displacement carries the summit up to a tenth of the radius off the edifice's nominal centre -- further than a
     *  cone's crater is wide -- so anything that stands on a rim or vents on a caldera floor has to start from here. */
    public double[] craterCentre(Edifice e) {return shapes[e.id()].craterCentre();}
    /** VC-3. The cone's summit axis in blocks: where the outline warp's displaced frame has its origin (the peak of the form before the
     *  crater's own offset), the point the magma chamber stands under. {x, z}. */
    public double[] apex(Edifice e) {return shapes[e.id()].frameAt(0,0);}

    /** The edifices whose reach covers this cell, or an empty array. */
    int[] near(int cell) {return cover[cell]==0?new int[0]:lists[cover[cell]-1];}

    /** The detailed form of one edifice alone at a block column (tests and pictures: what the edifice itself adds, none of its neighbours'). */
    double ownForm(Edifice e,double bx,double bz) {
        double[] s=new double[4];
        shapes[e.id()].eval(bx,bz,s,true);
        return s[0];
    }
    private void evaluate(int[] ids,double bx,double bz,double[] out,boolean detail) {
        double major=0,majorBody=0,minor=0,minorBody=0,k=0,field=0,fieldBody=0,fieldCover=0;boolean any=false;
        double[] s=new double[4];
        for(int id:ids) {
            var shape=shapes[id];
            double dx=bx-shape.e.x(),dz=bz-shape.e.z();
            if(dx*dx+dz*dz>=shape.reach2) continue;
            shape.eval(bx,bz,s,detail);
            switch(shape.e.kind()) {
                case STRATO,CALDERA,SHIELD -> {
                    if(!any) {major=s[0];majorBody=s[1];any=true;}
                    else {major=smoothMax(major,s[0]);majorBody=smoothMax(majorBody,s[1]);}
                    k=Math.max(k,s[2]);
                }
                case FIELD -> {
                    fieldBody=Math.max(fieldBody,s[1]);k=Math.max(k,s[2]);
                    if(s[3]>fieldCover) fieldCover=s[3];
                    field=Math.max(field,s[0]);
                }
                case CINDER,DOME,MAAR -> {minor+=s[0];minorBody+=s[1];}
            }
        }
        // A cone stands on a lava field, and on any flank, additively; the field itself floods (see at()). The coarse body
        // carries the field raised to its sheet, which is what the drainage sees of a lava plain.
        out[0]=major+minor;out[1]=Math.max(majorBody,fieldBody)+minorBody;out[2]=k;
        if(out.length>4) {out[3]=field;out[4]=fieldCover;}
    }
    /** A smooth maximum that is exact where either side is zero, so overlapping edifices meet in a saddle without lifting
     *  the ground round them. */
    static double smoothMax(double a,double b) {
        double w=.35*Math.max(0,Math.min(a,b));
        return w<1e-9?Math.max(a,b):Noise.smoothMax(a,b,w);
    }

    /** Which part of an edifice a column stands on. */
    public enum Part {CRATER,CALDERA_FLOOR,CALDERA_WALL,SUMMIT,FLANK,APRON,LOBE,CONE,FIELD}
    /** The edifice a column belongs to (the one standing highest over its own ground there), where on it the column
     *  stands ({@code t}, the warped radius as a share of the radius), which part, how far it stands over its ground, and
     *  whether it is on a fresh lava lobe. */
    public record Place(Edifice edifice,double t,Part part,double above,boolean lobe,double crater,int lobeIndex,double body) {
        public Place(Edifice edifice,double t,Part part,double above,boolean lobe,double crater) {this(edifice,t,part,above,lobe,crater,-1,above);}
        public Place(Edifice edifice,double t,Part part,double above,boolean lobe,double crater,int lobeIndex) {this(edifice,t,part,above,lobe,crater,lobeIndex,above);}
    }
    /** The place at a block column, or null off every edifice. */
    public Place place(double bx,double bz) {
        int cell=grid.cellAt(bx,bz);
        if(cover[cell]==0) return null;
        Place best=null;double[] s=new double[4];
        for(int id:lists[cover[cell]-1]) {
            var shape=shapes[id];
            double dx=bx-shape.e.x(),dz=bz-shape.e.z();
            if(dx*dx+dz*dz>=shape.reach2) continue;
            var p=shape.place(bx,bz,s);
            if(p==null) continue;
            // A cone on a flank or in a field is its own place wherever it stands over the ground; otherwise the edifice
            // standing highest there, the major before the field it shares ground with.
            if(best==null||p.part()==Part.CONE&&best.part()!=Part.CONE||rank(p)>rank(best)&&!(best.part()==Part.CONE&&p.part()!=Part.CONE)) best=p;
        }
        return best;
    }
    private static double rank(Place p) {return p.edifice().major()?1000+p.above():p.above();}
    /** The major edifice (a stratovolcano, caldera or shield) whose form stands highest at a position, or null. */
    private Edifice major(int[] ids,double bx,double bz) {
        Edifice best=null;double high=Double.NEGATIVE_INFINITY;double[] s=new double[4];
        for(int id:ids) {
            var shape=shapes[id];
            if(!shape.e.major()) continue;
            double dx=bx-shape.e.x(),dz=bz-shape.e.z();
            if(dx*dx+dz*dz>=shape.reach2) continue;
            var p=shape.place(bx,bz,s);
            if(p!=null&&p.above()>high) {high=p.above();best=shape.e;}
        }
        return best;
    }

    /** Which of the two volcano biomes a column is, if any. */
    public enum Claim {NONE,VOLCANO,CALDERA}
    /** The biome a column's volcano gives it. The VOLCANO is the bare edifice: a young cone's upper flank and summit, its
     *  crater, its fresh lava, the cones on it and a rift's lava plain; the line where vegetation takes over again climbs with the
     *  edifice's age and wanders with position at two scales, so it is nowhere a contour or a circle. The CALDERA is the
     *  ring wall and floor of a collapsed summit and the rim round it. Everything else on a volcano keeps the biome its climate gives it -- an old cone is
     *  forested to its summit, which is what a dormant volcano looks like. */
    public Claim claim(double bx,double bz) {
        var p=place(bx,bz);
        if(p==null) return Claim.NONE;
        var e=p.edifice();
        return switch(p.part()) {
            case CALDERA_FLOOR,CALDERA_WALL -> Claim.CALDERA;
            case CRATER -> Claim.VOLCANO;
            case CONE,FIELD -> Claim.VOLCANO;
            // VO-17b. A kipuka, the hummock two lava lobes split round, keeps the older ground and its forest.
            case LOBE -> lobeKipuka(e,p,bx,bz)?Claim.NONE:Claim.VOLCANO;
            case SUMMIT,FLANK,APRON -> {
                if(!bareAt(p,bx,bz)) yield Claim.NONE;
                yield e.kind()==Kind.CALDERA?Claim.CALDERA:Claim.VOLCANO;
            }
        };
    }
    /** What the bare ground of a volcano is made of. CINDER: the dark lapilli of a cone's slopes and rim, a
     *  summit's strew and a crater's floor (no red anywhere, VO-13); ASH: the grey tephra over a bare cone and its apron; TUFF: welded ash
     *  outcropping through it; IGNIMBRITE: the pumice-flow sheet round a caldera; PAHOEHOE and AA: a basalt flow's smooth
     *  ropy crust and its rubbly clinker; ANDESITE: a silicic flow's blocky rock; PUMICE: a caldera floor's froth; SULFUR:
     *  the crust round a fumarole. */
    public enum Cover {CINDER,ASH,TUFF,IGNIMBRITE,PAHOEHOE,AA,ANDESITE,PUMICE,SULFUR,
        /** VO-15, appended: the glass spines of a rhyolite lava dome (silica over {@link #RHYOLITE}) and nothing else. */
        OBSIDIAN,
        /** VO-18, appended: the rich vent's crust (a fumarole's inner core where the gas is strong). */
        POTENT_SULFUR}
    /** VX-1. A ground that was not given the sea level (no shore to measure from: no sea cliff, no causeway). */
    public static final int NO_SEA=Integer.MIN_VALUE;
    /** A bare volcanic column: its top cover, the cover under it, how many blocks deep the cover runs (the rock the
     *  edifice is made of, the lithology, below that), and a fumarole's chimney of sulfur built on it (0 for none,
     *  otherwise its height; the top block of the chimney is the orifice). */
    public record Ground(Cover top,Cover under,int depth,int chimney,double age,long unit,boolean dry,Strata strata,Cap snow,int sea) {
        /** A ground that is not a flow unit's: its age is -1. */
        public Ground(Cover top,Cover under,int depth,int chimney) {this(top,under,depth,chimney,-1,0,false,null,null,NO_SEA);}
        /** A flow unit's ground in a wet climate (the generator says where the column is dry: see {@link #withDry}). */
        public Ground(Cover top,Cover under,int depth,int chimney,double age,long unit) {this(top,under,depth,chimney,age,unit,false,null,null,NO_SEA);}
        public Ground(Cover top,Cover under,int depth,int chimney,double age,long unit,boolean dry) {this(top,under,depth,chimney,age,unit,dry,null,null,NO_SEA);}
        public Ground(Cover top,Cover under,int depth,int chimney,double age,long unit,boolean dry,Strata strata) {this(top,under,depth,chimney,age,unit,dry,strata,null,NO_SEA);}
        /** This ground with the column's aridity: only dry ground weathers aa to oxide rock. */
        public Ground withDry(boolean dry) {return new Ground(top,under,depth,chimney,age,unit,dry,strata,snow,sea);}
        /** VO-17a. This ground with the tephra beds a steep face or a gully floor shows (see {@link Strata}). */
        public Ground withStrata(Strata strata,int depth) {return new Ground(top,under,depth,chimney,age,unit,dry,strata,snow,sea);}
        /** VO-23. This ground under a snow or ice cap (laid as deep as the cap is thick, over the ground's own blocks). */
        public Ground withCap(Cap cap) {return new Ground(top,under,Math.max(depth,cap.thickness()),chimney,age,unit,dry,strata,cap,sea);}
        /** The 9-component form (every ground before VX-1): a ground that does not know the sea level. */
        public Ground(Cover top,Cover under,int depth,int chimney,double age,long unit,boolean dry,Strata strata,Cap snow) {this(top,under,depth,chimney,age,unit,dry,strata,snow,NO_SEA);}
        /** VX-1. This ground with the world's sea level (the shore the columnar basalt of a sea cliff and a causeway is measured from). */
        public Ground withSea(int sea) {return new Ground(top,under,depth,chimney,age,unit,dry,strata,snow,sea);}
        /** Whether this is a lava flow unit's rock (so its block is a function of type, age and depth only). */
        public boolean flowUnit() {return age>=0;}
    }
    /** What a volcano's ground is made of at a column, or null where the column keeps the soil its climate gives it. Every
     *  boundary is drawn at the column's position through noise at two scales, so no patch of it is a ring. */
    public Ground ground(double bx,double bz) {
        var p=place(bx,bz);
        if(p==null) return null;
        var g=groundAt(p,bx,bz);
        return g==null||g==LIP?g:strataOf(g,p,bx,bz).withSea(grid.config.seaLevel());
    }
    private Ground groundAt(Place p,double bx,double bz) {
        var e=p.edifice();
        boolean bare=switch(p.part()) {
            case SUMMIT,FLANK,APRON -> bareAt(p,bx,bz);
            default -> true;
        };
        if(!bare) return null;
        long sd=e.seed();double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
        // VO-16b. The tephra covers (ash, cinder, tuff) are drawn from ONE wide noise (41 blocks); the 11-block second octave that
        // speckled them is gone. A lava flow's rock is not drawn from noise at all: it is the flow unit's (see unitAt).
        double mix=Noise.value(sd^0x6A1L,rx/41,.4,rz/41);
        var vent=fumarole(e,p,bx,bz);
        if(vent!=null) return vent;
        if(e.kind()==Kind.DOME) return domeGround(e,p,bx,bz);
        if(e.kind()==Kind.MAAR) return maarGround(e,p,bx,bz);
        // VO-18 (2.4). The rim lip: a block or two of dark cinder either side of the crater's crest, all the way round (open where a sector collapse breached it).
        if(lip(e,bx,bz)) return LIP;
        if(p.part()==Part.LOBE&&lobeKipuka(e,p,bx,bz)) return null;
        Unit unit=unitAt(e,p,bx,bz);
        if(unit!=null&&unit.age()>SOIL_AGE) return null;
        return switch(p.part()) {
            // A cone is dark lapilli all over, rim to foot.
            case CONE -> new Ground(Cover.CINDER,Cover.CINDER,3,0);
            case FIELD -> flow(unit,(int)Math.ceil(e.height())+2);
            case LOBE -> flow(unit,silicic(e)?6:4);
            // A lava dome plugging the crater is blocky lava, the glassy andesite and its rubble, not the tephra round it.
            case CRATER -> e.summit()==DOME?flow(unit,4)
                    :e.kind()==Kind.SHIELD?flow(unit,3)
                    :new Ground(mix>.3?Cover.CINDER:Cover.ASH,Cover.ASH,3,0);
            case CALDERA_FLOOR -> new Ground(mix>.15?Cover.PUMICE:Cover.ASH,Cover.PUMICE,3,0);
            // The ring wall is the section through the ignimbrites the collapse cut: strip it to its beds.
            case CALDERA_WALL -> new Ground(mix>0?Cover.IGNIMBRITE:Cover.TUFF,Cover.TUFF,1,0);
            case SUMMIT,FLANK,APRON -> switch(e.kind()) {
                case SHIELD -> flow(unit,2);
                case CALDERA -> new Ground(mix>-.1?Cover.IGNIMBRITE:Cover.ASH,Cover.TUFF,2,0);
                default -> p.t()<.2+.08*mix?new Ground(mix>.1?Cover.CINDER:Cover.ASH,Cover.ASH,3,0)
                        :new Ground(mix>.38?Cover.TUFF:Cover.ASH,Cover.ASH,2,0);
            };
        };
    }
    // ------------------------------------------------------------------------------------------------------------------
    // VO-17a (design 2.3). Tephra beds in cuts, and reworked ash on gully floors.

    /** A face is steep, and shows its beds, over this rise per run (45 degrees); gentler ground shows the top unit only. */
    public static final double STEEP=1.0;
    /** The beds of a cut: the unit under the top is {@code BAND_MIN} to {@code BAND_MIN+BAND_SPAN-1} blocks thick, warped by up to
     *  {@code BAND_WARP} blocks by noise {@code BAND_WARP_LENGTH} blocks long. */
    public static final int BAND_MIN=3,BAND_SPAN=5,BAND_REACH=8;
    public static final double BAND_WARP=2,BAND_WARP_LENGTH=60;
    /** A carve under this many blocks below the uneroded cone is not looked at for a face or a gully (flat ground costs one read). */
    static final double CUT_LOOK=.25;
    /** What one unit of a cut is. {@code TOP} is the ground's own top unit (its cover, or the flow); the rest are the beds under it. */
    public enum Bed {TOP,ASH,TUFF,GRAVEL,LAVA,CALCITE}
    /** What a column shows of the beds: {@code cut} is how far its surface stands BELOW the edifice's uneroded profile ({@code H0}, the
     *  model's body before gullies and crater carving), so the depth of a block under that profile is its depth under the surface plus
     *  the cut and a bed is a function of that depth only: the beds drape the old cone and a gully shows them as nested V's. {@code slope}
     *  is the surface's rise per run (0 where the column was not looked at); {@code floor} is a gully floor, which carries reworked ash. */
    public record Strata(long seed,double silica,double cut,double slope,boolean floor,Lahar lahar) {
        /** A column that is not in a lahar valley (every strata before VX-11). */
        public Strata(long seed,double silica,double cut,double slope,boolean floor) {this(seed,silica,cut,slope,floor,null);}
        /** Whether this column shows its beds: a face steeper than {@link Volcanoes#STEEP}. */
        public boolean steep() {return slope>STEEP;}
    }
    /** VX-11. A gully floor that a lahar filled: the seed of the fill (see {@link LaharFill}) and the tree of the forest it drowned. */
    public record Lahar(long seed,LaharFill.Tree tree) {}
    /** VX-11. A lahar fills the floors of a stratovolcano's or caldera's gullies from this share of the radius out to a ragged end between about
     *  .25 and .85 of it, along about half the bearings (value noise on the circle round the vent, so a fill is a tongue down some of the
     *  gullies and not a ring). Pure in its arguments. */
    public static final double LAHAR_FROM=.25;
    public static boolean laharValley(Edifice e,double t,double bx,double bz) {
        if(e.kind()!=Kind.STRATO&&e.kind()!=Kind.CALDERA) return false;
        if(t<LAHAR_FROM) return false;
        double a=Math.atan2(bz-e.z(),bx-e.x()),c=Math.cos(a),s=Math.sin(a);
        if(Noise.value(e.seed()^0x1A4A4L,c*2.4,.3,s*2.4)<0) return false;
        double end=.55+.30*Noise.value(e.seed()^0x1A4A5L,c*3.1+7,.6,s*3.1)+.06*Noise.value(e.seed()^0x1A4A6L,bx/37,.4,bz/37);
        return t<end;
    }
    private static long bedHash(long seed,int k) {return Noise.mix(seed^0xBED5L^(long)k*0x9E3779B97F4A7C15L);}
    /** Thickness of the k-th unit of an edifice's sequence, 3 to 7 blocks. */
    public static int bandThickness(long seed,int k) {return BAND_MIN+(int)Math.floor(BAND_SPAN*Noise.unit(bedHash(seed,k)));}
    /** The bed the k-th unit is, before it is made different from the unit above: ash, tuff, gravel, basalt (andesite for a silicic edifice)
     *  and a little calcite for the pale tephra; the silicic edifice has more tuff and calcite, the mafic more lava and gravel. */
    static Bed pick(long seed,double silica,int k) {
        double sil=Noise.clamp(silica/RHYOLITE,0,1),u=Noise.unit(bedHash(seed,k)^0x77L);
        double calcite=.05+.08*sil,lava=.36-.16*sil,gravel=.14-.04*sil,rest=1-calcite-lava-gravel,ash=rest*(.55-.15*sil);
        if((u-=calcite)<0) return Bed.CALCITE;
        if((u-=lava)<0) return Bed.LAVA;
        if((u-=gravel)<0) return Bed.GRAVEL;
        return u<ash?Bed.ASH:Bed.TUFF;
    }
    /** The bed at {@code d} blocks under an edifice's uneroded surface (already warped): the top unit down to its thickness, then
     *  hashed units of 3 to 7 blocks, no unit the same as the one above. Pure in (edifice, d): the same depth under the old
     *  cone is the same bed at every radius. */
    public static Bed bedAt(long seed,double silica,double d) {
        if(d<0) return Bed.TOP;
        double edge=bandThickness(seed,0);
        if(d<edge) return Bed.TOP;
        Bed prev=Bed.TOP,bed=Bed.TOP;
        for(int k=1;k<100;k++) {
            bed=pick(seed,silica,k);
            if(bed==prev) bed=Bed.values()[1+(bed.ordinal())%(Bed.values().length-1)];
            edge+=bandThickness(seed,k);
            if(d<edge) return bed;
            prev=bed;
        }
        return bed;
    }
    /** The warp of the beds at a block column, +-{@link #BAND_WARP} blocks, a noise {@link #BAND_WARP_LENGTH} blocks long. */
    public static double bandWarp(long seed,double bx,double bz) {
        return BAND_WARP*Noise.value(seed^0xBEDAL,bx/BAND_WARP_LENGTH,.3,bz/BAND_WARP_LENGTH);
    }
    /** The bed of a block {@code depth} under the surface of a column with this strata, or TOP where the column shows only its top unit. */
    public static Bed bedOf(Strata st,int depth,double bx,double bz) {
        return bedAt(st.seed(),st.silica(),depth+st.cut()+bandWarp(st.seed(),bx,bz));
    }
    /** The surface (the rise of the model's own surface) at a column: {@code above} of its edifice's shape. */
    private double above(Shape sh,double bx,double bz,double[] s) {sh.eval(bx,bz,s,true);return s[0];}
    /** The share of a gully's deepest carve at which a column is on its floor (about the middle third of its width). */
    public static final double GULLY_FLOOR=.7;
    /** The gully-floor cut at a radius share {@code t}: the carve over which a column is on the bottom of a gully. A gully's axis is
     *  {@code gully*H*(v1+.5*v2)*(.6+.8*min(1,1.6t))} deep (see {@code Shape.gullies}; v2, the finer octave, comes in from t=.38 to .58), so the
     *  most it can be is {@code gully*H*(1+.5*smooth((t-.38)/.2))*(.6+.8*min(1,1.6t))}; the floor is where the carve is {@link #GULLY_FLOOR} of that or more, at
     *  least a block. */
    double gullyFloorCut(Edifice e,double t) {
        var sh=shapes[e.id()];
        return Math.max(1.0,GULLY_FLOOR*sh.gully*sh.H*(1+.5*Noise.smooth(Noise.clamp((t-.38)/.2,0,1)))*(.6+.8*Math.min(1,t*1.6)));
    }
    /** VO-17a. The ground with what its beds show. Only columns carved under the old cone, or in a crater, are looked at (flat and
     *  plain flank ground costs nothing); of those a face steeper than {@link #STEEP} shows its beds (and is laid deeper, so the
     *  face has them to show) and a tephra column on a gully floor carries reworked ash over gravel. Lava domes, maars, fumaroles and
     *  summit pavement keep their own ground. */
    private Ground strataOf(Ground g,Place p,double bx,double bz) {
        var e=p.edifice();
        if(g.chimney()>0||g.top()==Cover.SULFUR||g.top()==Cover.POTENT_SULFUR||g.top()==Cover.OBSIDIAN||g.top()==Cover.PUMICE||e.kind()==Kind.DOME||e.kind()==Kind.MAAR) return g;
        double cut=p.body()-p.above();
        boolean wall=p.part()==Part.CRATER||p.part()==Part.CALDERA_WALL;
        if(cut<CUT_LOOK&&!wall) return g;
        var sh=shapes[e.id()];double[] s=new double[4];
        double gx=(above(sh,bx+1,bz,s)-above(sh,bx-1,bz,s))/2,gz=(above(sh,bx,bz+1,s)-above(sh,bx,bz-1,s))/2;
        double slope=Math.hypot(gx,gz);
        boolean tephra=!g.flowUnit()&&(g.top()==Cover.CINDER||g.top()==Cover.ASH||g.top()==Cover.TUFF||g.top()==Cover.IGNIMBRITE);
        boolean floor=!wall&&slope<=STEEP&&tephra&&cut>=gullyFloorCut(e,p.t());
        if(slope<=STEEP&&!floor) return g;
        // VX-11. A floor in a lahar valley carries the buried forests' fill, laid as deep as the fill goes.
        Lahar lahar=null;
        if(floor&&laharValley(e,p.t(),bx,bz))
            lahar=new Lahar(Noise.mix(e.seed()^0x1A4A7L),LaharFill.tree(e.seed(),grid.latitude(grid.cellAt(bx,bz)),wetAt(bx,bz)));
        var st=new Strata(e.seed(),e.silica(),cut,slope,floor,lahar);
        // A steep face is laid as deep as it is high, so that it has beds to show.
        int depth=slope>STEEP?Math.max(g.depth(),Math.min(BAND_REACH,(int)Math.ceil(slope)+2)):Math.max(g.depth(),lahar!=null?LaharFill.DEPTH:floor?3:0);
        return g.withStrata(st,depth);
    }

    // ------------------------------------------------------------------------------------------------------------------
    // VO-23 (design 2.13). Snow and ice on a high cone, melted out of the gullies and round the vents.

    /** The regional snowline on the model's [-1,1] temperature scale (the line the rivers' snowmelt source uses): colder ground keeps snow. */
    public static final double SNOWLINE=-.2;
    /** Blocks of rise over the snowline at which a large cone (radius over {@link #ICE_MIN_RADIUS}) is capped with ice, not just snow. */
    public static final double ICE_ABOVE=30;
    public static final double ICE_MIN_RADIUS=250;
    /** A column this near a fumarole's orifice (blocks, from the vent's centre) is warm bare ground and keeps no snow. */
    public static final int VENT_MELT=6;
    /** The snow edge is patchy over this many blocks of rise (the cover thickens from bare rock to a full white over it), and the line wanders by
     *  +-{@link #SNOW_RAG} temperature (about 9 blocks of rise) over {@link #SNOW_RAG_LENGTH} blocks, so it never draws a contour. */
    public static final double SNOW_EDGE=8,SNOW_RAG=.04,SNOW_RAG_LENGTH=31;
    /** A face steeper than this rise per run (1.5 times a bed face's) throws its snow off and shows its beds. */
    public static final double SNOW_CLING=1.5;
    /** Snow is a block deeper every 20 blocks of rise (to 3); ice is two blocks and a block deeper every 25 (to 6). */
    public static final int SNOW_MAX=3,ICE_MIN=2,ICE_MAX=6;
    public static final double SNOW_STEP=20,ICE_STEP=25;
    /** Thickness counts whole blocks. A seasonal dusting has zero whole blocks. */
    public record Cap(boolean ice,int thickness,long seed,double rise) {
        public Cap(boolean ice,int thickness,long seed) {
            this(ice,thickness,seed,ice?ICE_ABOVE:thickness*SNOW_STEP);
        }
        public int layers() {
            return ice||rise>=SNOW_STEP?0:Math.clamp(1+(int)Math.floor(7*rise/SNOW_STEP),1,7);
        }
        /** At a steep break in cover, end the cap with a thin lip on the native rock. */
        public Cap edge(double drop,boolean neighbourCovered) {
            return drop>=2&&!neighbourCovered&&thickness>0?new Cap(false,0,seed,Math.nextDown(SNOW_STEP)):this;
        }
    }
    /** How far a column stands above the snowline in blocks of rise, with the line ragged by noise: positive means the climate keeps snow
     *  there. {@code temperature} is the model's temperature at the column (it already carries the elevation lapse). */
    public static double riseOverSnowline(long seed,double temperature,double bx,double bz) {
        double rag=SNOW_RAG*Noise.value(seed^0x5A0FL,bx/SNOW_RAG_LENGTH,.2,bz/SNOW_RAG_LENGTH);
        return (SNOWLINE-(temperature+rag))/PlanetModel.LAPSE_PER_METRE;
    }
    /** The cap a column of this edifice carries at this rise over the snowline, or null for none: patchy over the first {@link #SNOW_EDGE}
     *  blocks, snow to ice at {@link #ICE_ABOVE} on a large cone. Pure in (edifice, column, rise). */
    static Cap capFor(Edifice e,double bx,double bz,double rise) {
        if(rise<=0) return null;
        double patch=.5+.5*Noise.value(e.seed()^0x5C0L,bx/13,.3,bz/13);
        if(patch>Noise.clamp(rise/SNOW_EDGE,0,1)) return null;
        if(rise>=ICE_ABOVE&&e.radius()>ICE_MIN_RADIUS)
            return new Cap(true,Math.min(ICE_MAX,ICE_MIN+(int)Math.floor((rise-ICE_ABOVE)/ICE_STEP)),e.seed(),rise);
        return new Cap(false,Math.min(SNOW_MAX,(int)Math.floor(rise/SNOW_STEP)),e.seed(),rise);
    }
    /** The share of a young cone's venting zone (crater and upper rim) that is warm bare ground, in blobs about 23 blocks across, by youth: a
     *  fully active cone is about four fifths bare, a cone just young enough to vent about half. The warm share fades to nothing over the outer
     *  two fifths of the zone, so the snow comes back by degrees and not at a circle. */
    static boolean warm(Edifice e,Place p,double bx,double bz) {
        double edge=e.crater()/e.radius()+FUMAROLE_REACH;
        double fade=Noise.clamp((edge-p.t())/(.4*edge),0,1);
        return .5+.5*Noise.value(e.seed()^0x3E1L,bx/23,.1,bz/23)<(.25+.5*e.youth())*fade;
    }
    /** Whether a column is within {@link #VENT_MELT} blocks of a fumarole's orifice. Cheap off the venting zone: only a young cone's crater
     *  and upper rim have vents at all. */
    boolean nearVent(Edifice e,Place p,int bx,int bz) {
        if(e.youth()<.45||e.kind()==Kind.CINDER||e.kind()==Kind.FIELD||e.kind()==Kind.DOME||e.kind()==Kind.MAAR) return false;
        // A caldera wall can protrude past the nominal summit radius. Use the actual orifices
        // there, even when the neighbouring column belongs to the flank.
        if(e.kind()!=Kind.CALDERA&&p.t()>e.crater()/e.radius()+FUMAROLE_REACH+3*VENT_MELT/e.radius())return false;
        for(var o:orifices(e,bx-VENT_MELT,bz-VENT_MELT,bx+VENT_MELT,bz+VENT_MELT))
            if(Math.hypot(bx-o.x(),bz-o.z())<=VENT_MELT) return true;
        return false;
    }
    /** VO-23 (2.13). This bare ground under the snow or ice its climate keeps, or the ground itself where it stays bare: a column of
     *  {@code temperature} (the model's, at the surface) above the regional snowline, EXCEPT a gully floor (the meltwater channel: it
     *  carries reworked ash, not snow), a face steeper than {@link #SNOW_CLING}, a fresh flow (still warm), the warm blobs of a young cone's venting crater and rim,
     *  and any column within {@link #VENT_MELT} blocks of a fumarole's orifice (bare warm ground). Fumarole sulfur and chimneys are never capped.
     *  The generator asks this once per bare column (the one hook, with the surface sample's temperature). */
    public Ground snowCover(Ground g,double bx,double bz,double temperature) {
        if(g==null||g.chimney()>0||g.top()==Cover.SULFUR||g.top()==Cover.POTENT_SULFUR) return g;
        var p=place(bx,bz);
        if(p==null) return g;
        var e=p.edifice();
        double rise=riseOverSnowline(e.seed(),temperature,bx,bz);
        if(rise<=0) return g;
        var st=g.strata();
        if(st!=null&&(st.floor()||st.slope()>SNOW_CLING)) return g;
        if(g.flowUnit()&&g.age()<FRESH_FLOW) return g;
        if(venting(e,p)&&warm(e,p,bx,bz)) return g;
        var cap=capFor(e,bx,bz,rise);
        if(cap==null||nearVent(e,p,(int)Math.floor(bx),(int)Math.floor(bz))) return g;
        return g.withCap(cap);
    }
    /** Shared by the surface writer and the ice-cave roof check. Look at model columns only.
     *  Reading a partly built neighbour chunk instead would make the edge depend on generation order. */
    public Ground snowCoverAt(PlanetModel model,Ground g,int x,int z,PlanetModel.Sample sample) {
        var covered=snowCover(g,x,z,sample.temperature());
        if(covered==null||covered.snow()==null||covered.snow().thickness()==0)return covered;
        var cap=covered.snow();
        for(int side=0;side<4;side++) {
            int nx=x+(side==0?-1:side==1?1:0),nz=z+(side==2?-1:side==3?1:0);
            var next=model.column(nx,nz);
            double drop=Math.floor(sample.height())-Math.floor(next.height());
            if(drop<2)continue;
            var other=snowCover(ground(nx,nz),nx,nz,next.temperature());
            var edge=cap.edge(drop,other!=null&&other.snow()!=null);
            if(edge!=cap)return g.withCap(edge);
        }
        return covered;
    }
    /** The age under which a lava flow unit is fresh (still warm: it keeps no snow, and shows its fresh skin); {@code VolcanoColumn.FRESH} is this. */
    public static final double FRESH_FLOW=.2;

    /** VO-16b (design 2.2). A lava flow unit: the lobe (or tongue, or sector of a shield) a column stands on. {@code id} names it,
     *  {@code age} is its share of life (0 fresh, over {@link #SOIL_AGE} weathered to soil), {@code cover} its rock type (PAHOEHOE,
     *  AA or ANDESITE). Everything about the rock a unit shows is a function of these three and the depth under its top. */
    public record Unit(long id,double age,Cover cover) {}
    /** The share of life past which a flow has weathered to soil and the column keeps its climate's ground. */
    public static final double SOIL_AGE=.8;
    private Ground flow(Unit u,int depth) {
        if(u==null) return new Ground(Cover.ASH,Cover.ASH,depth,0);
        return new Ground(u.cover(),u.cover()==Cover.ANDESITE?Cover.ANDESITE:Cover.PAHOEHOE,depth,0,u.age(),u.id());
    }
    /** The flow unit at a column of the lava parts of an edifice (a lobe, a lava field's tongue, a shield's flow sector, a crater
     *  dome), or null where the ground is tephra. A pure function of (edifice, position). A lobe is its own unit; a field is cut
     *  into tongues stretched along the way it runs; a shield into sectors down its radii and rings across them; every cell
     *  edge is warped by a 17-block noise so a unit's outline is ragged, never a grid. The unit has ONE age and ONE type, so
     *  its rock changes at its edge and nowhere inside it. */
    public Unit unitAt(Edifice e,Place p,double bx,double bz) {
        long sd=e.seed();long id;double recency=Noise.unit(sd^0x6BBL);
        if(p.part()==Part.LOBE&&p.lobeIndex()>=0) {
            var all=shapes[e.id()].lobes;
            id=Noise.mix(all[p.lobeIndex()].seed()^0x7E1L);
            // Lobes are listed in the order they ran: the last is the newest.
            recency=all.length>1?p.lobeIndex()/(double)(all.length-1):1;
        }
        else {
            double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
            double wa=3*Noise.value(sd^0x6B5L,rz/17,.3,rx/17),wc=3*Noise.value(sd^0x6B6L,rx/17,.9,rz/17);
            switch(e.kind()) {
                case FIELD -> {
                    double c=Math.cos(e.breachBearing()),sn=Math.sin(e.breachBearing()),along=bx*c+bz*sn,across=-bx*sn+bz*c;
                    // Tongues: long down the run, narrow across it; the cell edges wander with a 130-block noise as well.
                    double ya=along+wa+60*Noise.value(sd^0x6B7L,along/130,.2,across/60),yc=across+wc+9*Noise.value(sd^0x6B8L,across/45,.6,along/130);
                    id=Noise.mix(sd^0xF1E1DL^(long)Math.floor(ya/FIELD_TONGUE_LENGTH)*0x9E3779B97F4A7C15L^(long)Math.floor(yc/FIELD_TONGUE_WIDTH)*0x632BE59BD9B4E019L);
                    recency=Noise.unit(id^0x5A2L);
                }
                case SHIELD -> {
                    double dx=bx-e.x(),dz=bz-e.z(),r=Math.hypot(dx,dz);
                    int sectors=5+(int)Math.round(5*e.youth());
                    double theta=Math.atan2(dz,dx)/(2*Math.PI)*sectors+.7*Noise.value(sd^0x6B9L,r/(.35*e.radius()),.2,.2)+wa/Math.max(8,r)*sectors/(2*Math.PI);
                    double ring=r/(.5*e.radius())+.25*Noise.value(sd^0x6BAL,rx/60,.5,rz/60)+wc/(.5*e.radius());
                    id=Noise.mix(sd^0x5EC7L^(long)Math.floor(theta)*0x9E3779B97F4A7C15L^(long)Math.floor(ring)*0x632BE59BD9B4E019L);
                    // Which sector ran last is the sector's own (a function of its id: a cell hash can name one unit from two rings).
                    recency=Noise.unit(id^0x5A2L);
                }
                case STRATO,CALDERA,CINDER -> {
                    if(p.part()!=Part.CRATER||e.summit()!=DOME) return null;
                    id=Noise.mix(sd^0xD0E5L);
                }
                default -> {return null;}
            }
        }
        double u=Noise.unit(id^0x5A1L);
        // The age is the edifice's (a young one's flows are young) and the flow's own place in its order: the newest flow of a young
        // edifice is fresh (under .2: the ropy pahoehoe), so a young shield or field carries it.
        double age=Noise.clamp(((1-e.youth())*(.5+.9*u)+.22*u)*(1-.8*recency*e.youth()),0,1);
        Cover cover;
        if(rockSilicic(e)) cover=Cover.ANDESITE;
        else {
            double slope=e.height()/Math.max(1,e.radius());
            double aa=e.kind()==Kind.SHIELD?(slope>.12?.6:.25):e.kind()==Kind.FIELD?.3:.75;
            cover=Noise.unit(id^0x77L)<aa?Cover.AA:Cover.PAHOEHOE;
        }
        return new Unit(id,age,cover);
    }
    /** The tongue size of a lava field's flow units, in blocks along its run and across it. */
    static final double FIELD_TONGUE_LENGTH=200,FIELD_TONGUE_WIDTH=44;
    /** VO-15. A lava dome's ground: the pile is the lava itself, blocky andesite (the mix of andesite and blackstone VolcanoContent
     *  lays for ANDESITE) all the way down to the old ground; a rhyolite dome (silica over {@link #RHYOLITE}) shows glassy obsidian
     *  where its spines stand; the skirt of rubble round the foot is dark loose scree. */
    private Ground domeGround(Edifice e,Place p,double bx,double bz) {
        if(shapes[e.id()].spinesAt(bx,bz)>.5) return new Ground(Cover.OBSIDIAN,Cover.ANDESITE,3,0);
        if(p.t()<DOME_CORE) return new Ground(Cover.ANDESITE,Cover.ANDESITE,(int)Math.ceil(e.height())+2,0);
        return new Ground(Cover.CINDER,Cover.ANDESITE,2,0);
    }
    /** VO-15. A maar's ground: a ring of tuff bedded with dark gravel and ash, the beds showing as bands that follow the ring (a
     *  section of the ring cuts them round the crater, wandering with the ground's own noise), over tuff; a crater floor of ash. */
    private Ground maarGround(Edifice e,Place p,double bx,double bz) {
        if(p.part()==Part.CRATER) return new Ground(Cover.ASH,Cover.TUFF,3,0);
        double dx=bx-e.x(),dz=bz-e.z(),r=Math.hypot(dx,dz);long sd=e.seed();
        double bed=r/4.2+1.6*Noise.value(sd^0x6B1L,dx*.8/9-dz*.6/9,.3,dx*.6/9+dz*.8/9);
        int band=Math.floorMod((int)Math.floor(bed),4);
        Cover top=switch(band) {case 0,2 -> Cover.TUFF;case 1 -> Cover.CINDER;default -> Cover.ASH;};
        return new Ground(top,Cover.TUFF,4,0);
    }
    /** How much taller a fissure's spatter rampart stands than its footing's slope alone gives (VO-13, see {@code cones}). */
    static final double SPATTER_RISE=2.0;
    /** The most a lava field thickens where it floods a hollow, in metres: a flow front stands as a low wall, not a dam. */
    public static final double FIELD_FILL=18;
    /** Metres of rim a fumarole field reaches out onto the upper cone past its crater, as a share of the radius. */
    static final double FUMAROLE_REACH=.1;
    /** Spacing of the fumarole lattice in blocks, and the share of its points that vent where the ground is venting at
     *  all. Fumaroles gather: they stand where the ground is cracked and the gas comes up, in fields with bare rock
     *  between them, not evenly over a crater. {@link #FUMAROLE_GATHER} is the length of that gathering in blocks, and
     *  {@link #FUMAROLE_GROUND} the share of the field the gas reaches at all -- a wall sprinkled evenly with sulfur at
     *  every thirteenth block read as a lattice on the caldera's rim view. */
    static final double FUMAROLE_CELL=13,FUMAROLE_SHARE=.7,FUMAROLE_GATHER=85,FUMAROLE_GROUND=.42;
    /** A fumarole's sulfur at a column, or null: in a young volcano's crater and on the upper cone round it, vents on a
     *  jittered lattice (a pure function of position, so every chunk agrees), each a patch of sulfur crust a few blocks
     *  across with, at its centre, a chimney of sulfur a block or three high topped by its orifice. */
    Ground fumarole(Edifice e,Place p,double bx,double bz) {
        if(!venting(e,p)) return null;
        int cx=(int)Math.floor(bx/FUMAROLE_CELL),cz=(int)Math.floor(bz/FUMAROLE_CELL);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            double[] vent=vent(e,cx+dx,cz+dz);
            if(vent==null) continue;
            double vx=vent[0],vz=vent[1],radius=vent[2],d=Math.hypot(bx+.5-vx,bz+.5-vz);
            long h=ventHash(e,cx+dx,cz+dz);
            double ragged=radius*(1+.3*Noise.value(h^4,bx/2.3,.5,bz/2.3));
            if(d>ragged) continue;
            int chimney=(int)Math.floor(bx)==(int)Math.floor(vx)&&(int)Math.floor(bz)==(int)Math.floor(vz)?chimneyHeight(h):0;
            // VO-18. A rich vent's inner core is potent sulfur; the rest of the patch is plain vanilla sulfur.
            Cover crust=vent[3]>0&&d<Math.max(ragged*RICH_CORE,1.0)?Cover.POTENT_SULFUR:Cover.SULFUR;
            return new Ground(crust,Cover.SULFUR,2,chimney);
        }
        return null;
    }
    /** VO-18. The ground of the rim lip: it keeps its own two blocks of cinder (no tephra beds read into it). */
    private static final Ground LIP=new Ground(Cover.CINDER,Cover.CINDER,2,0);
    /** VO-18. Whether a column is on the rim lip of a stratovolcano's crater: within {@link #LIP_MIN} to {@link #LIP_MAX} blocks of the rim crest (the width
     *  wanders along the rim, 2 to 4 blocks across the lip), not where a breach opens the rim. */
    boolean lip(Edifice e,double bx,double bz) {
        if(e.kind()!=Kind.STRATO||e.crater()<=0||e.summit()==NONE) return false;
        double gap=shapes[e.id()].rimGap(bx,bz);
        if(Double.isNaN(gap)||Math.abs(gap)>LIP_MAX) return false;
        double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
        double half=LIP_MIN+(LIP_MAX-LIP_MIN)*Noise.clamp(.5+.5*Noise.value(e.seed()^0x1B1L,rx/7,.3,rz/7),0,1);
        return Math.abs(gap)<=half;
    }
    /** VO-18. The signed distance of a column from an edifice's rim crest in blocks (negative inside), NaN where the rim is breached: for tests and pictures. */
    public double rimGap(Edifice e,double bx,double bz) {return shapes[e.id()].rimGap(bx,bz);}
    /** Whether an edifice's ground at a place is fumarole ground: a young crater, caldera wall or upper summit. */
    private static boolean venting(Edifice e,Place p) {
        if(e.youth()<.45||e.kind()==Kind.CINDER||e.kind()==Kind.FIELD||e.kind()==Kind.DOME||e.kind()==Kind.MAAR) return false;
        return p.part()==Part.CRATER||p.part()==Part.CALDERA_WALL||p.part()==Part.SUMMIT&&p.t()<e.crater()/e.radius()+FUMAROLE_REACH;
    }
    private static long ventHash(Edifice e,int ix,int iz) {
        return Noise.mix((e.seed()^0xF0A1L)^ix*0x9E3779B97F4A7C15L^iz*0x632BE59BD9B4E019L);
    }
    /** VO-18. The share of vents that are rich (a core of potent sulfur, a potent chimney) and the share of the patch's radius that core covers. */
    public static final double RICH_SHARE=.3,RICH_CORE=.5;
    /** Whether the vent whose chimney stands at a column is rich: read from the same hash the lattice uses, so the chimney and the crust agree. */
    public boolean richVent(Edifice e,int bx,int bz) {
        int cx=(int)Math.floor((double)bx/FUMAROLE_CELL),cz=(int)Math.floor((double)bz/FUMAROLE_CELL);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            double[] vent=vent(e,cx+dx,cz+dz);
            if(vent!=null&&(int)Math.floor(vent[0])==bx&&(int)Math.floor(vent[1])==bz) return vent[3]>0;
        }
        return false;
    }
    private static int chimneyHeight(long h) {return 1+(int)Math.floor(3*Noise.unit(h^5));}
    /** The vent on one cell of the fumarole lattice as {x, z, patch radius}, or null where the cell has none: a pure function
     *  of the edifice and the cell, so every chunk and the gas field agree on where the vents are. */
    private static double[] vent(Edifice e,int ix,int iz) {
        long sd=e.seed()^0xF0A1L;
        long h=ventHash(e,ix,iz);
        double vx=(ix+.15+.7*Noise.unit(h^1))*FUMAROLE_CELL,vz=(iz+.15+.7*Noise.unit(h^2))*FUMAROLE_CELL;
        // Read at the VENT, so a gathering's edge never cuts a patch in half, and at two lengths, so the fields
        // themselves vary in size and reach: most of a crater is bare rock between them.
        double gas=.5+.5*(Noise.value(sd^0x9A5L,vx/FUMAROLE_GATHER,0,vz/FUMAROLE_GATHER)*.68
                +Noise.value(sd^0x9A6L,vx/(FUMAROLE_GATHER*2.7),0,vz/(FUMAROLE_GATHER*2.7))*.32);
        double gather=Noise.clamp((gas-(1-FUMAROLE_GROUND))/.22,0,1);
        if(gather<=0||Noise.unit(h)>=FUMAROLE_SHARE*e.youth()*gather) return null;
        return new double[]{vx,vz,1.3+2.4*Noise.unit(h^3),Noise.unit(h^6)<RICH_SHARE?1:0};
    }
    /** A fumarole's orifice: the column of the top block of its sulfur chimney, and the chimney's height over the ground. */
    public record Orifice(int x,int z,int chimney) {}
    /** Every fumarole orifice of an edifice whose lattice cell touches the rectangle (blocks, inclusive), found from the lattice
     *  and not from a scan of columns: the same vents {@link #ground} lays, for the gas field and the haze. */
    public List<Orifice> orifices(Edifice e,double minX,double minZ,double maxX,double maxZ) {
        var out=new ArrayList<Orifice>();
        if(e.youth()<.45||e.kind()==Kind.CINDER||e.kind()==Kind.FIELD||e.kind()==Kind.DOME||e.kind()==Kind.MAAR) return out;
        // vent() keeps each centre between 15% and 85% of its own 13-block lattice cell.
        int x0=(int)Math.floor(minX/FUMAROLE_CELL),x1=(int)Math.floor(maxX/FUMAROLE_CELL);
        int z0=(int)Math.floor(minZ/FUMAROLE_CELL),z1=(int)Math.floor(maxZ/FUMAROLE_CELL);
        for(int iz=z0;iz<=z1;iz++) for(int ix=x0;ix<=x1;ix++) {
            double[] vent=vent(e,ix,iz);
            if(vent==null) continue;
            int bx=(int)Math.floor(vent[0]),bz=(int)Math.floor(vent[1]);
            if(bx<minX||bx>maxX||bz<minZ||bz>maxZ) continue;
            var p=place(bx,bz);
            if(p==null||p.edifice()!=e||!venting(e,p)) continue;
            // Where the generator lays no bare ground there is no chimney, so no vent.
            if(p.part()==Part.SUMMIT&&!bareAt(p,bx,bz)) continue;
            out.add(new Orifice(bx,bz,chimneyHeight(ventHash(e,ix,iz))));
        }
        return out;
    }
    // ------------------------------------------------------------------------------------------------------------------
    // VO-17b (design 2.3). The bare line by age AND rain, the age of a column, and the kipuka.

    /** The age (a share of an edifice's life) under which ground is still bare, by how wet the country is: a dry flank stays bare for centuries
     *  (3/4 of a life), a wet one greens in decades (1/4). {@code wet} is the model's moisture in [0,1]. */
    public static double bareAge(double wet) {return .25+.5*(1-Noise.clamp(wet,0,1));}
    /** A tephra column's age as a share of the edifice's own age at the summit: the upper flank is the newest fall, the foot the oldest. */
    public static final double SUMMIT_AGE=.4;
    /** The age of the ground at a radius share {@code t} where it is not a lava flow unit's (tephra, soil): the edifice's age, the summit fresher. */
    public static double columnAge(Edifice e,double t) {
        return Noise.clamp((1-e.youth())*(SUMMIT_AGE+(1-SUMMIT_AGE)*Noise.clamp(t,0,1)),0,1);
    }
    /** The radius share of the live summit (the bare line's floor) and of the furthest a young cone's bare ground runs (its ceiling), as the
     *  line's old youth ramp had them: strato .16 to .78, shield .1 to .65, caldera rim+.06 to rim+.26. */
    static double[] lineRange(Edifice e) {
        double R=e.radius();
        return switch(e.kind()) {
            case STRATO -> new double[]{.16,.78};
            case SHIELD -> new double[]{.1,.65};
            case CALDERA -> new double[]{e.crater()/R+.06,e.crater()/R+.26};
            default -> new double[]{0,0};
        };
    }
    /** The live summit: a stratovolcano still young enough to vent (youth .3 rising to .5) keeps its crater and rim bare whatever the rain and the wandering,
     *  out to a third as far again as the rim and a twentieth of the radius. */
    static double live(Edifice e) {
        if(e.kind()!=Kind.STRATO||e.crater()<=0) return 0;
        return Noise.clamp((e.youth()-.3)/.2,0,1)*(1.35*e.crater()/e.radius()+.05);
    }
    /** The radius share the bare ground runs out to, before the wandering: where {@code columnAge(t) < bareAge(wet)}, kept between the live summit
     *  and the furthest the cone's tephra and flows reached. */
    public static double line(Edifice e,double wet) {
        var range=lineRange(e);
        double age=1-e.youth(),a=bareAge(wet);
        double at=age<1e-6?range[1]:(a/age-SUMMIT_AGE)/(1-SUMMIT_AGE);
        return Noise.clamp(at,range[0],range[1]);
    }
    /** Trees climb a gully floor higher than the interfluves beside it, by this many blocks of rise. */
    public static final double GULLY_CLIMB=12;
    /** Whether a column of an edifice's flank is bare: above the line vegetation has climbed back to, which is where the ground is younger than the
     *  rain lets it stay bare (see {@link #bareAge}). {@code gullyFloor}: a gully floor, where the trees climb {@link #GULLY_CLIMB} blocks higher.
     *  Pure in its arguments. */
    public static boolean bare(Edifice e,double t,double bx,double bz,double wet,boolean gullyFloor) {
        double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8,R=e.radius();
        if(e.kind()!=Kind.STRATO&&e.kind()!=Kind.SHIELD&&e.kind()!=Kind.CALDERA) return false;
        double line=line(e,wet);
        // Wandering at three scales, by a good share of the zone's own width: at a tenth of the radius the caldera's bare
        // rim read as a ring with a wobble in it. The vegetation climbs back up the flank in tongues and the bare ground
        // runs down it in others, as it does where the last eruptions' flows and falls were not evenly spread.
        line+=.19*Noise.value(e.seed()^0xBA7EL,rx/(.45*R),.2,rz/(.45*R))+.08*Noise.value(e.seed()^0xBA7FL,rz/(.13*R),.6,rx/(.13*R))
                +.03*Noise.value(e.seed()^0xBA80L,rx/(.04*R),.9,rz/(.04*R));
        if(gullyFloor) line-=GULLY_CLIMB/Math.max(20,1.5*e.height());
        return t<Math.max(line,live(e));
    }
    /** Whether the column of this place is bare: the pure rule with the model's moisture here and whether the column is on a gully floor. */
    private boolean bareAt(Place p,double bx,double bz) {
        var e=p.edifice();
        boolean floor=false;
        if(e.kind()==Kind.STRATO||e.kind()==Kind.SHIELD||e.kind()==Kind.CALDERA) {
            double cut=p.body()-p.above();
            floor=cut>=CUT_LOOK&&cut>=gullyFloorCut(e,p.t());
        }
        return bare(e,p.t(),bx,bz,wetAt(bx,bz),floor);
    }

    /** The model's moisture per coarse cell, bound by the planet once its climate is final (null on a bare test edifice set: a neutral .5 is used). */
    private volatile float[] moisture;
    void bindMoisture(float[] field) {moisture=field;}
    /** How wet the country is at a column, from the model's moisture field interpolated (never the cell's step); .5 when no climate is bound. */
    public double wetAt(double bx,double bz) {
        var m=moisture;
        if(m==null) return .5;
        var fp=grid.facePoint(bx,bz);
        return grid.interpolate(m,fp.face(),fp.u(),fp.v());
    }

    /** The kipuka rule: part of a flow lobe's ground is a hummock the lava split round, which keeps the older surface and its forest, in islands
     *  about {@link #KIPUKA_SIZE} blocks across (value noise over {@link #KIPUKA_LEVEL}), never on the first stretch of the flow below its vent. */
    public static final double KIPUKA_SIZE=37,KIPUKA_LEVEL=.58,KIPUKA_FROM=.25;
    boolean lobeKipuka(Edifice e,Place p,double bx,double bz) {
        if(p.part()!=Part.LOBE||p.t()<KIPUKA_FROM) return false;
        double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
        return Noise.value(e.seed()^0x6B1FL,rx/KIPUKA_SIZE,.5,rz/KIPUKA_SIZE)>KIPUKA_LEVEL;
    }

    /** What a volcano's ground is at a column as a plant sees it. {@code age} is the share of the edifice's life the ground has weathered (a flow
     *  unit's own, else {@link #columnAge}); {@code ground} the bare ground the generator lays, or null where the column keeps the soil its climate
     *  gives it; {@code blast} in [0,1] how far downwind of the breach the column lies (ash fell most there). */
    public record Succession(Edifice edifice,Part part,double age,Ground ground,double wet,double blast) {
        public boolean bare() {return ground!=null;}
    }
    /** How hard the ash fell at a column: the cosine of its bearing from the vent against the breach (the wind), squared, thinning to nothing at
     *  1.2 radii. Pure. */
    public static double blast(Edifice e,double bx,double bz) {
        double dx=bx-e.x(),dz=bz-e.z(),r=Math.hypot(dx,dz);
        if(r<1e-6) return 1;
        double c=Math.max(0,Math.cos(Math.atan2(dz,dx)-e.breachBearing()));
        return c*c*Noise.clamp(1.2-r/e.radius(),0,1);
    }
    /** The succession facts of a column, or null where no volcano stands. */
    public Succession succession(double bx,double bz) {
        var p=place(bx,bz);
        if(p==null) return null;
        var e=p.edifice();
        var g=ground(bx,bz);
        double age=columnAge(e,p.t());
        if(g!=null&&g.flowUnit()) age=g.age();
        else if(g==null&&(p.part()==Part.LOBE||p.part()==Part.FIELD)) {var u=unitAt(e,p,bx,bz);if(u!=null) age=u.age();}
        return new Succession(e,p.part(),age,g,wetAt(bx,bz),blast(e,bx,bz));
    }

    // ------------------------------------------------------------------------------------------------------------------
    // The form of one edifice.

    /** A lava flow down a flank: the bearing of its vent from the centre, where it starts and ends as a share of the
     *  radius, its widest half-width in blocks, its thickness at the front in metres, how far its course swings in
     *  half-widths, and for a branch the flow it left ({@code parent}, else -1) and how fast it drifts off it. */
    record Lobe(double bearing,double t0,double t1,double half,double thick,double wander,long seed,int parent,double drift) {}

    final class Shape {
        final Edifice e;final double R,H,cos,sin,invElong,reach2,rc,warp;final Lobe[] lobes;
        /** Test hook (VO-16b): false draws the lobes without the levee and snout lip, to read what the lip adds. */
        boolean lip=true;
        final double gully,barranco,ox,oz,floorDepth;final double[] rift;
        /** VO-18. The lava pool's mean radius (0 where none). */
        final double poolR;
        /** VO-18. How many collapse terraces the crater's inner wall carries (fixed per crater, from its nominal wall width). */
        final int terraceN;
        /** A stratovolcano's concave cone: the nominal rim's share of the radius, the power flank's height and fall there,
         *  and the rounded summit's height, which the whole profile is divided by so the virtual apex is the height. */
        final double coneRim,coneAt,coneFall,coneTop;
        /** A lava field's flows: per sheet, its vent (along and across the strike, blocks), heading, length, half-width at
         *  the vent, thickness and a noise salt. */
        final double[][] sheets;
        Shape(Edifice e) {
            this.e=e;R=e.radius();H=e.height();cos=Math.cos(e.bearing());sin=Math.sin(e.bearing());invElong=1/e.elongation();
            reach2=e.reach()*e.reach();rc=e.crater();
            warp=warp(e.kind());
            // Gully depth as a share of the height: an old wet cone is cut into ribs, a young one barely scored.
            gully=switch(e.kind()) {case STRATO,CALDERA->.02+.10*e.erosion();case SHIELD->.015+.12*e.erosion();case CINDER->.03*e.erosion();case FIELD,DOME,MAAR->0;};
            // The big radial valleys, in the body as well as the surface, so the coarse drainage runs down them and a river
            // on the flank is in a barranco rather than on a ruled radius of the grid.
            barranco=switch(e.kind()) {case STRATO,CALDERA->.018+.07*e.erosion();case SHIELD->.012+.10*e.erosion();default->0;};
            long s=e.seed();
            // The crater stands a little off the centre of the cone it tops, as a vent that has wandered does.
            double off=e.kind()==Kind.MAAR?0:rc*.25*Noise.unit(s^0x0FFL);double a=2*Math.PI*Noise.unit(s^0x0FEL);
            ox=off*Math.cos(a);oz=off*Math.sin(a);
            floorDepth=e.craterDepth();
            terraceN=terraceCount(s,.42*rc);
            // VO-18. A lava pool: 6 to 20 blocks across (and under a third of the crater's radius), off the crater's centre, its basin cut 2 to 4 blocks
            // under the floor; none where there is no lava lake.
            if(e.summit()==LAVA_LAKE&&rc>0) {
                poolR=Math.max(3,Math.min((POOL_DIAMETER[0]+(POOL_DIAMETER[1]-POOL_DIAMETER[0])*Noise.unit(s^0x700L))/2,.3*rc));
            } else poolR=0;
            coneRim=Math.min(.3,rc/R);
            coneAt=Math.pow(1-coneRim,e.profile());coneFall=e.profile()*Math.pow(1-coneRim,e.profile()-1);
            coneTop=coneAt+coneFall*coneRim/2;
            // A shield's rift zones: two or three bearings its flank is pushed out along.
            if(e.kind()==Kind.SHIELD) {
                int n=Noise.unit(s^0x51L)<.45?3:2;rift=new double[n];
                rift[0]=e.bearing();rift[1]=e.bearing()+Math.PI+(Noise.unit(s^0x52L)-.5)*1.1;
                if(n==3) rift[2]=e.bearing()+Math.PI*(.45+.2*Noise.unit(s^0x53L))*(Noise.unit(s^0x54L)<.5?1:-1);
            } else rift=new double[0];
            lobes=Volcanoes.lobes(e);
            if(e.kind()==Kind.FIELD) {
                var rng=new SplittableRandom(e.seed()^0x5EE7L);int n=4+rng.nextInt(4);
                sheets=new double[n][];
                for(int i=0;i<n;i++) {
                    // Vents strung along the rift; each flow runs off down the ground's fall (the field's breach bearing is the
                    // coarse ground's downhill at its centre, read at siting), spreading either side of it.
                    double va=(rng.nextDouble()*2-1)*R*.6,vc=(rng.nextDouble()*2-1)*R*e.elongation()*.3;
                    double heading=e.breachBearing()-e.bearing()+(rng.nextDouble()-.5)*1.5;
                    double length=R*(.35+.55*rng.nextDouble()),width=R*(.1+.14*rng.nextDouble());
                    sheets[i]=new double[]{va,vc,heading,length,width,H*(.55+.6*rng.nextDouble()),rng.nextLong()};
                }
            } else sheets=new double[0][];
        }
        private volatile Lake lake;private volatile boolean lakeKnown;
        /** The crater's lake, read once from the finished ground: rays from the crater's centre find the rim's crest on
         *  every bearing, the lowest crest is where it would spill, and the water stands a freeboard under that. None where
         *  the basin would hold less than a metre and a half. */
        Lake lake(java.util.function.DoubleBinaryOperator ground) {
            if(lakeKnown) return lake;
            // Sampling ground can fork erosion work on the same pool as other callers.
            // Race the deterministic surveys, then publish just one result (including absence).
            Lake candidate=surveyLake(ground);
            synchronized(this) {
                if(!lakeKnown) {
                    lake=candidate;
                    lakeKnown=true;
                }
                return lake;
            }
        }
        private Lake surveyLake(java.util.function.DoubleBinaryOperator ground) {
            double[] centre=craterCentre();
            double cx=centre[0],cz=centre[1],reach=rc*1.55+8;
            float[] crest=new float[LAKE_RAYS];double spill=Double.POSITIVE_INFINITY,floor=Double.POSITIVE_INFINITY;
            for(int k=0;k<LAKE_RAYS;k++) {
                double a=2*Math.PI*k/LAKE_RAYS,ca=Math.cos(a),sa=Math.sin(a);
                double best=Double.NEGATIVE_INFINITY,at=reach;
                for(double r=0;r<=reach;r+=LAKE_STEP) {
                    double g=ground.applyAsDouble(cx+ca*r,cz+sa*r);
                    if(r<rc*.55) floor=Math.min(floor,g);
                    else if(r>=rc*.4&&g>best) {best=g;at=r;}
                }
                crest[k]=(float)at;spill=Math.min(spill,best);
            }
            double level=Math.floor(spill-LAKE_FREEBOARD)+.0;
            return level-floor>=1.5?new Lake(level,floor,cx,cz,crest):null;
        }
        /** The crater's centre in blocks: where the displaced frame's origin (the crater offset) lands, found by fixed-point
         *  steps through the outline warp. */
        double[] craterCentre() {return frameAt(ox,oz);}
        /** Where the displaced frame's point (lx, lz) lands in blocks. */
        double[] frameAt(double lx,double lz) {
            double dx=lx,dz=lz;
            for(int i=0;i<10;i++) {double[] w=warpAt(dx,dz);dx=lx-w[0];dz=lz-w[1];}
            return new double[]{e.x()+dx,e.z()+dz};
        }
        /** VO-18. The pool's radius on a bearing: its mean radius with an edge that wanders (never a circle). */
        double poolRadius(double theta) {
            return poolR*(1+.28*Noise.value(e.seed()^0x704L,Math.cos(theta)*1.4,.5,Math.sin(theta)*1.4));
        }
        private volatile Lake pool;private volatile boolean poolKnown;
        /** VO-18. The lava pool as a lake: a flat spot is looked for on the crater floor (thirty-two hashed centres within half of the crater's radius of
         *  its centre, the one whose ring of ground, four blocks past the pool's crest, varies least), the pool's centre and per-bearing crest (its edge with a
         *  block of slack) are kept, and the level stands a block under the lowest ground on that ring, so every column of the ring is over the lava. The
         *  generator digs the basin to {@link #POOL_THICKNESS} blocks under the level and builds the shore band up to it (a closed rock basin). None where the
         *  best ring varies more than {@link #POOL_FLAT} blocks (the dug wall would show) or the basin would hold less than a block. */
        Lake pool(java.util.function.DoubleBinaryOperator ground) {
            if(poolKnown) return pool;
            // Sampling ground can fork erosion work on the same pool as other callers.
            // Race the deterministic surveys, then publish just one result (including absence).
            Lake candidate=surveyPool(ground);
            synchronized(this) {
                if(!poolKnown) {
                    pool=candidate;
                    poolKnown=true;
                }
                return pool;
            }
        }
        private Lake surveyPool(java.util.function.DoubleBinaryOperator ground) {
            Lake made=null;
            if(poolR>0) {
                double best=Double.POSITIVE_INFINITY;
                for(int c=0;c<32;c++) {
                    double od=c==0?0:.5*rc*Math.sqrt(Noise.unit(e.seed()^0x710L^c)),oa=2*Math.PI*Noise.unit(e.seed()^0x720L^c);
                    double[] at=frameAt(ox+od*Math.cos(oa),oz+od*Math.sin(oa));
                    float[] crest=new float[LAKE_RAYS];double ring=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY,floor=Double.POSITIVE_INFINITY;
                    for(int k=0;k<LAKE_RAYS;k++) {
                        double a=2*Math.PI*k/LAKE_RAYS,ca=Math.cos(a),sa=Math.sin(a);
                        crest[k]=(float)(poolRadius(a)*1.15+1);
                        double g=ground.applyAsDouble(at[0]+ca*(crest[k]+POOL_SHORE+1),at[1]+sa*(crest[k]+POOL_SHORE+1));
                        ring=Math.min(ring,g);high=Math.max(high,g);
                        floor=Math.min(floor,ground.applyAsDouble(at[0]+ca*crest[k]*.4,at[1]+sa*crest[k]*.4));
                    }
                    double spread=high-ring;
                    if(spread<best&&spread<=POOL_FLAT) {
                        best=spread;
                        made=new Lake(Math.floor(ring)-1,Math.floor(ring)-1-POOL_THICKNESS(e.seed()),at[0],at[1],crest);
                    }
                }
            }
            return made;
        }
        /** VO-18. Blocks the column stands out from the rim crest (negative inside the crater), read in the displaced frame the rim is drawn in; NaN
         *  where a breached crater is open (there is no rim to lip). */
        double rimGap(double bx,double bz) {
            double dx=bx-e.x(),dz=bz-e.z();
            double[] w=warpAt(dx,dz);
            double ddx=dx+w[0],ddz=dz+w[1],cx=ddx-ox,cz=ddz-oz,r=Math.hypot(cx,cz);
            double rimR=rimRadius(cx,cz,e.kind()==Kind.CALDERA);
            if(e.summit()==BREACHED) {
                double bc=Math.cos(e.breachBearing()),bs=Math.sin(e.breachBearing());
                double along=cx*bc+cz*bs,across=-cx*bs+cz*bc;
                double width=rimR*(.95+1.6*Noise.clamp(along/(.55*R),0,1))*(1+.12*Noise.value(e.seed()^0xE1L,along/(.2*R),.3,.5));
                if(along>0&&Math.abs(across)<width) return Double.NaN;
            }
            return r-rimR;
        }
        /** The outline warp's displacement at a local offset, in blocks. */
        double[] warpAt(double dx,double dz) {
            double rx=dx*.8-dz*.6,rz=dx*.6+dz*.8,f=1/(.8*R);long s=e.seed();
            double wx=Noise.value(s^0xA1L,rx*f,.3,rz*f)+.45*Noise.value(s^0xA3L,rx*f*2.4,.7,rz*f*2.4);
            double wz=Noise.value(s^0xA2L,rx*f,.3,rz*f)+.45*Noise.value(s^0xA4L,rx*f*2.4,.7,rz*f*2.4);
            return new double[]{warp*R*wx,warp*R*wz};
        }
        /** out: {E, body, damping}. */
        void eval(double bx,double bz,double[] out,boolean detail) {
            double dx=bx-e.x(),dz=bz-e.z();
            // Outline warp: the whole form is drawn at a displaced position, so no contour of it is a circle.
            double rx=dx*.8-dz*.6,rz=dx*.6+dz*.8,f=1/(.8*R);long s=e.seed();
            double wx=Noise.value(s^0xA1L,rx*f,.3,rz*f)+.45*Noise.value(s^0xA3L,rx*f*2.4,.7,rz*f*2.4);
            double wz=Noise.value(s^0xA2L,rx*f,.3,rz*f)+.45*Noise.value(s^0xA4L,rx*f*2.4,.7,rz*f*2.4);
            dx+=warp*R*wx;dz+=warp*R*wz;
            double a=dx*cos+dz*sin,c=(-dx*sin+dz*cos)*invElong;
            double t=Math.sqrt(a*a+c*c)/R;
            switch(e.kind()) {
                case STRATO,CALDERA -> strato(dx,dz,t,out,detail);
                case SHIELD -> shield(dx,dz,a,c,t,out,detail);
                case CINDER -> cinder(dx,dz,t,out,detail);
                case FIELD -> field(dx,dz,out);
                case DOME -> dome(dx,dz,t,out,detail);
                case MAAR -> maar(dx,dz,out,detail);
            }
        }
        /** VO-15. A lava dome: a stiff pile with a crown nearly flat and sides nearly sheer (one minus a high power of the radius, so the
         *  edge keeps a finite slope, about 50 degrees, and the form has no seam), standing in a skirt of its own scree that runs out to the foot, a fifth of its height. Blocky: two scales of
         *  roughness. A rhyolite dome (silica over {@link #RHYOLITE}) carries spines, narrow glass spikes along its crown. The body
         *  the coarse field holds is the smooth pile. */
        private void dome(double dx,double dz,double t,double[] out,boolean detail) {
            double q=t/DOME_CORE;
            double core=q<1?1-Math.pow(q,2.6):0;
            double skirt=1-Noise.smooth(Noise.clamp((t-.4)/.6,0,1));
            double body=H*(.8*core+.2*skirt);
            if(!detail) {out[0]=body;out[1]=body;out[2]=0;return;}
            double rx=dx*.8-dz*.6,rz=dx*.6+dz*.8;long s=e.seed();
            double foot=1-Noise.smooth(Noise.clamp((t-.7)/.3,0,1));
            double rough=H*foot*(.05*Noise.value(s^0xD01L,rx/9,.3,rz/9)+.03*Noise.value(s^0xD02L,rz/3.5,.8,rx/3.5));
            out[0]=Math.max(0,body+rough+spines(dx,dz,t));out[1]=body;out[2]=0;
        }
        /** The height of the glass spines of a rhyolite dome at a warped offset, in metres: none under the silica bar, none off the pile. */
        double spines(double dx,double dz,double t) {
            if(e.silica()<RHYOLITE||t>=DOME_CORE*.9) return 0;
            double rx=dx*.8-dz*.6,rz=dx*.6+dz*.8;long s=e.seed();
            double n=Noise.value(s^0xD03L,rx/5.5,.5,rz/5.5);
            double spike=Noise.smooth(Noise.clamp((n-.3)/.4,0,1));
            double crown=Noise.smooth(Noise.clamp((1-t/(DOME_CORE*.9))/.45,0,1));
            return spike*crown*(3+7*(.5+.5*Noise.value(s^0xD04L,rz/23,.2,rx/23)));
        }
        /** The spine height at a block column, found as the form is: through the outline's displacement. */
        double spinesAt(double bx,double bz) {
            double dx=bx-e.x(),dz=bz-e.z();
            double[] w=warpAt(dx,dz);dx+=w[0];dz+=w[1];
            double a=dx*cos+dz*sin,c=(-dx*sin+dz*cos)*invElong;
            return spines(dx,dz,Math.sqrt(a*a+c*c)/R);
        }
        /** VO-15. A maar: a ring of ejecta (tuff) round an explosion crater cut BELOW the old ground. {@code H} is the ring's crest
         *  over the old ground, the edifice's {@code craterDepth} the floor's depth under it. The ring thins out to the foot; the
         *  coarse field holds the ring with the crater filled to the rim, the detail cuts the hollow (which is why the closed hollow is
         *  held against the erosion, see {@link #holds}). Like a cinder cone, a dome and a maar stand ON the ground and replace none of its
         *  regional relief (damping 0): a pile damped to the fraction of a rift valley's trench stood the whole trench's depth taller. */
        private void maar(double dx,double dz,double[] out,boolean detail) {
            double r=Math.hypot(dx,dz),rimR=rimRadius(dx,dz,false),top=.9*H;
            double s=Noise.clamp((r-rimR)/Math.max(1,R-rimR),0,1);
            double ring=r<rimR?top:top*Math.pow(1-s,1.8);
            if(!detail) {out[0]=ring;out[1]=ring;out[2]=0;return;}
            double cut=(top+floorDepth)*Noise.smooth(Noise.clamp((rimR-r)/(.5*rimR),0,1));
            // The ejecta lie thickest just outside the rim, and the floor is a little uneven.
            double lip=.1*H*Math.exp(-sq((r-rimR*1.12)/(.35*rimR+1)));
            double floorNoise=r<rimR?.5*Noise.value(e.seed()^0xD05L,dx/6,.4,dz/6)*Noise.smooth(Noise.clamp((rimR*.6-r)/(.2*rimR),0,1)):0;
            out[0]=ring+lip-cut+floorNoise;out[1]=ring;out[2]=0;
        }
        /** The cone's profile, 1 at its (virtual) apex to 0 at its foot. A stratovolcano's is CONCAVE: the power flank
         *  steepens toward the summit, 30 to 35 degrees on the upper cone easing to 5 or 10 on the lower flank (Fuji, Mayon),
         *  which is its silhouette; above the nominal rim it rounds over to a finite apex with the same fall where the two
         *  meet, so the body (the cone with its crater filled) has no needle and the rim stands at nine tenths of the height.
         *  At the old exponents, 1.5 to 2.4 with no rounding, the upper cone stood at twenty degrees and the whole read as a
         *  shield. A caldera keeps the gentler stump its collapse left. */
        private double flankStrato(double t) {
            double cone;
            if(t>=1) cone=0;
            else if(e.kind()!=Kind.STRATO) cone=Math.pow(1-t,e.profile());
            else if(t>=coneRim) cone=Math.pow(1-t,e.profile())/coneTop;
            else {double d=coneRim-t;cone=(coneAt+coneFall*d-coneFall*d*d/(2*coneRim))/coneTop;}
            // The apron: ash, lahars and reworked debris spread round the foot, a few percent of the height, thinning out.
            double apron=t<STRATO_REACH?Noise.smooth(Noise.clamp((STRATO_REACH-t)/.6,0,1)):0;
            return H*(cone+.045*apron);
        }
        private void strato(double dx,double dz,double t,double[] out,boolean detail) {
            double outer=flankStrato(t)-barrancos(dx,dz,t,Math.max(.16,1.3*rc/R));
            double cx=dx-ox,cz=dz-oz,r=Math.hypot(cx,cz);
            boolean caldera=e.kind()==Kind.CALDERA;
            double rimR=rimRadius(cx,cz,caldera);
            // The rim stands where the flank reaches the crater's radius. The body is the whole cone, crater and all filled:
            // a summit plateau cut off at the rim was a flat the coarse drainage routed straight across, and the sampler then
            // cut that river through both walls of the caldera. Off a peak, the coarse water runs away on every side.
            double rimH=flankStrato(Noise.clamp(rimR/R,0,1));
            double body=outer;
            double k=1-Noise.smooth(Noise.clamp((t-.8)/(STRATO_REACH-.8),0,1));
            if(!detail) {out[0]=body;out[1]=body;out[2]=k;return;}
            double surface=outer;
            // The crater (or caldera): an inner wall down from the rim to a dished floor. min() with the flank, so the rim is
            // a sharp crest wherever the two meet and the outline is wherever the inner surface undercuts the flank.
            double wall=caldera?.16*rimR:.42*rimR;
            double rimLift=caldera?0:rimR*.10*(.6+.4*Noise.value(e.seed()^0xB1L,cx/(.7*rimR+1),.2,cz/(.7*rimR+1)));
            double depth=floorDepth*(caldera?1:(.85+.3*Noise.value(e.seed()^0xB2L,cx/(rimR+1),.9,cz/(rimR+1))));
            double inner=rimH+rimLift*Math.exp(-sq((r-rimR)/(.45*rimR+1)))
                    -depth*(caldera?calderaSteps(e.seed(),(rimR-r)/wall):terraces(e.seed(),terraceN,rimR-r,wall))+depth*(caldera?.22:.12)*sq(Noise.clamp(r/rimR,0,1));
            if(!caldera) surface+=rimLift*Math.exp(-sq((r-rimR)/(.45*rimR+1)));
            surface=Math.min(surface,inner);
            double floor=rimH-depth;
            switch(e.summit()) {
                case DOME -> {
                    // A lava dome squeezed up into the crater: steep-sided, blocky, its outline lobed.
                    double rd=rimR*.62*(1+.18*Noise.value(e.seed()^0xD1L,cx/(.4*rimR+1),.4,cz/(.4*rimR+1)));
                    double q=r/rd;
                    if(q<1) surface=Math.max(surface,floor+depth*.92*Math.pow(1-q*q,.45));
                }
                case BREACHED -> surface=Math.min(surface,breach(dx,dz,rimR,rimH,floor));
                case LAKE_CONE -> {
                    // A cone grown back on the caldera floor, off its centre: Wizard Island.
                    double px=cx-rimR*.28*Math.cos(e.breachBearing()),pz=cz-rimR*.28*Math.sin(e.breachBearing());
                    double rr=Math.hypot(px,pz),cr=rimR*.2,ch=depth*.55;
                    if(rr<cr) {
                        double cone=ch*Math.pow(1-rr/cr,1.1),pit=ch*.3*Noise.smooth(Noise.clamp((cr*.28-rr)/(cr*.12),0,1));
                        surface=Math.max(surface,floor+cone-pit);
                    }
                }
                case RESURGENT -> {
                    double rr=Math.hypot(cx+rimR*.12,cz-rimR*.08),rd=rimR*.58;
                    if(rr<rd) surface=Math.max(surface,floor+depth*.38*sq(1-sq(rr/rd)));
                }
                default -> {}
            }
            // Gullies down the flank, then the lava lobes over them.
            double gullied=surface-gullies(dx,dz,t,Math.max(.14,1.25*rimR/R));
            out[0]=lobes(dx,dz,t,surface,gullied);out[1]=body;out[2]=k;
        }
        /** VO-15 (2.10). The share of a caldera's depth the inner wall has fallen at {@code s} (0 at the rim to 1 at the floor's foot): two
         *  scarps with a gently sloping slump bench between them, the bench .34 to .54 of the way down. */
        static double calderaSteps(long seed,double s) {
            double bench=.34+.2*Noise.unit(seed^0xCB3L);
            double upper=Noise.smooth(Noise.clamp(s/.5,0,1)),lower=Noise.smooth(Noise.clamp((s-.6)/.4,0,1));
            return bench*upper+(1-bench)*lower+.04*Noise.clamp(s,0,1)*(1-lower)*(upper);
        }
        /** VO-18 (2.4). The share of a crater's depth its inner wall has fallen at {@code d} blocks in from the rim, for a wall {@code wall} blocks wide: two
         *  or three collapse terraces, each a bench {@link #TERRACE_BENCH}[0] to [1] blocks wide at a hashed depth, with a scarp between. Walls under
         *  {@link #TERRACE_MIN_WALL} blocks (tiny craters) fall in one smooth slope. Monotone, 0 at the rim, 1 at the foot. */
        static double terraces(long seed,int n,double d,double wall) {
            if(d<=0) return 0;
            if(d>=wall) return 1;
            if(n==0) return Noise.smooth(d/wall);
            double[] bench=new double[n],share=new double[n+1];double benches=0,total=0;
            for(int i=0;i<n;i++) {bench[i]=TERRACE_BENCH[0]+(TERRACE_BENCH[1]-TERRACE_BENCH[0])*Noise.unit(seed^0x7E0L^i);benches+=bench[i];}
            for(int i=0;i<=n;i++) {share[i]=.6+.8*Noise.unit(seed^0x7E8L^i);total+=share[i];}
            // Scarps share the rest of the wall in proportion to the depth they drop, so a deeper scarp is a longer one (never under 2 blocks).
            // A narrow wall shrinks its benches so every scarp keeps its two blocks (the profile always ends at the wall's foot).
            double avail=wall-2.0*(n+1);
            if(benches>avail) {double k=avail/benches;for(int i=0;i<n;i++) bench[i]*=k;benches=avail;}
            double extra=wall-benches-2.0*(n+1);double x=0,fall=0;
            for(int i=0;i<=n;i++) {
                double drop=share[i]/total,len=2+extra*drop;
                if(d<x+len) return fall+drop*Noise.smooth((d-x)/len)*.98;
                x+=len;fall+=drop*.98;
                if(i<n) {
                    if(d<x+bench[i]) return fall+drop*.02*(d-x)/bench[i];
                    x+=bench[i];fall+=drop*.02;
                }
            }
            return Noise.clamp(fall,0,1);
        }
        /** How many terraces a wall of this width carries: none under {@link #TERRACE_MIN_WALL}, two to three in a wide one. */
        static int terraceCount(long seed,double wall) {
            if(wall<TERRACE_MIN_WALL) return 0;
            return wall>=2.2*TERRACE_MIN_WALL&&Noise.unit(seed^0x7E9L)<.5?3:2;
        }
        /** The crater's rim radius at a point, in blocks: its nominal radius varied with POSITION at two scales, so the rim is
         *  irregular with no bearing it is undefined at. A caldera's wall is scalloped by the slumps that widened it. */
        private double rimRadius(double cx,double cz,boolean caldera) {
            double f=1/(rc*.9+1),rx=cx*.6+cz*.8,rz=-cx*.8+cz*.6;
            double n=.17*Noise.value(e.seed()^0xC1L,rx*f,.1,rz*f)+.07*Noise.value(e.seed()^0xC2L,rx*f*2.7,.5,rz*f*2.7);
            if(caldera) n+=.09*Math.abs(Noise.value(e.seed()^0xC3L,rx*f*1.8,.8,rz*f*1.8))-.04;
            return rc*(1+n);
        }
        /** A sector collapse: a horseshoe amphitheatre from the crater down one flank, its floor dipping out more gently than
         *  the flank so it runs out where it meets the flank, its walls steep. */
        private double breach(double dx,double dz,double rimR,double rimH,double floor) {
            double bc=Math.cos(e.breachBearing()),bs=Math.sin(e.breachBearing());
            double along=(dx-ox)*bc+(dz-oz)*bs,across=-(dx-ox)*bs+(dz-oz)*bc;
            double width=rimR*(.95+1.6*Noise.clamp(along/(.55*R),0,1))*(1+.12*Noise.value(e.seed()^0xE1L,along/(.2*R),.3,.5));
            double dip=H/R*.55;
            double plane=floor-dip*Math.max(0,along)+Math.max(0,-along)*2.2;
            return plane+1.6*Math.max(0,Math.abs(across)-width);
        }
        private void shield(double dx,double dz,double a,double c,double t,double[] out,boolean detail) {
            double q=1.5+.8*e.elongation();
            double base=t<1?Math.pow(1-Math.pow(t,q),e.profile()):0;
            // Rift zones: ridges out along two or three bearings, pushing the shield out into lobes along them.
            double r=Math.hypot(dx,dz),theta=Math.atan2(dz,dx),zones=0;
            for(double b:rift) {
                double d=wrap(theta-b),along=r*Math.cos(d),across=r*Math.sin(d);
                if(along<=0) continue;
                double w=R*(.11+.05*Noise.value(e.seed()^0x5A0L,along/(.3*R),.2,.5));
                zones=Math.max(zones,Math.exp(-sq(across/w))*Math.pow(Math.max(0,1-along/(1.12*R)),1.3));
            }
            double body=H*(base+.10*zones*(1-base))-barrancos(dx,dz,t,Math.max(.14,1.5*rc/R));
            double k=1-Noise.smooth(Noise.clamp((t-.75)/(SHIELD_REACH-.75),0,1));
            if(!detail||rc<=0) {
                if(!detail) {out[0]=body;out[1]=body;out[2]=k;return;}
            }
            double surface=body;
            if(rc>0&&e.summit()!=NONE) {
                // A pit crater or summit caldera: sheer walls round a flat floor, as Kilauea's.
                double cx=dx-ox,cz=dz-oz,rr=Math.hypot(cx,cz),rimR=rimRadius(cx,cz,true);
                double rimH=H*(Math.pow(1-Math.pow(Noise.clamp(rimR/R,0,1),q),e.profile()));
                double pit=rimH-floorDepth*Noise.smooth(Noise.clamp((rimR-rr)/(.10*rimR+2),0,1));
                surface=Math.min(surface,pit);
            }
            double gullied=surface-gullies(dx,dz,t,Math.max(.12,1.4*rc/R));
            out[0]=lobes(dx,dz,t,surface,gullied);out[1]=body;out[2]=k;
        }
        private void cinder(double dx,double dz,double t,double[] out,boolean detail) {
            double tc=Noise.clamp(rc/R,.05,.6);
            // Straight flanks at the angle of repose, a rounded foot, and a flat top the crater is cut into.
            double lin=Noise.clamp((1-t)/(1-tc),0,1);
            double cone=H*Noise.smooth(Noise.clamp(lin*1.35,0,1))*(.35+.65*lin)/(1.0);
            double body=Math.min(cone,H);
            if(!detail) {out[0]=body;out[1]=body;out[2]=0;return;}
            double cx=dx-ox,cz=dz-oz,r=Math.hypot(cx,cz),rimR=rimRadius(cx,cz,false);
            double rimH=H*Noise.smooth(Noise.clamp((1-rimR/R)/(1-tc)*1.35,0,1))*(.35+.65*Noise.clamp((1-rimR/R)/(1-tc),0,1));
            double lift=H*.08*Math.exp(-sq((r-rimR)/(.4*rimR+1)));
            double inner=rimH+lift-floorDepth*Noise.smooth(Noise.clamp((rimR-r)/(.55*rimR+1),0,1));
            double surface=Math.min(cone+lift,inner);
            if(e.summit()==BREACHED) surface=Math.min(surface,breach(dx,dz,rimR,rimH,rimH-floorDepth)+0*H);
            double gullied=surface-gullies(dx,dz,t,.7);
            out[0]=Math.max(0,lobes(dx,dz,t,surface,gullied));out[1]=body;out[2]=0;
        }
        /** A lava plain, as the flows that made it: sheets a few metres thick, each from a vent near the rift's axis out
         *  along its own course, lobed at the margin and wider at the front where it spread, the later ones lying over the
         *  earlier with their fronts standing as low steps. Never an outline drawn round the field. */
        private void field(double dx,double dz,double[] out) {
            double a=dx*cos+dz*sin,c=-dx*sin+dz*cos,rx=dx*.8-dz*.6,rz=dx*.6+dz*.8;
            double sheet=0,cover=0;
            for(var f:sheets) {
                double pa=a-f[0],pc=c-f[1],ca=Math.cos(f[2]),sa=Math.sin(f[2]);
                double along=pa*ca+pc*sa,lateral=-pa*sa+pc*ca;
                double grow=Noise.clamp(along/f[3],0,1);
                double w=f[4]*(.45+.75*grow)*(1+.3*Noise.value(e.seed()^(long)f[6],rx/(.9*f[4]),.3,rz/(.9*f[4])));
                double q=Math.sqrt(sq(lateral/w)+sq(Math.max(0,along-f[3])/(.8*w))+sq(Math.max(0,-along)/(.6*w)));
                double in=Noise.smooth(Noise.clamp((1-q)/.2,0,1));
                sheet=Math.max(sheet,f[5]*in);cover=Math.max(cover,in);
            }
            out[0]=sheet;out[1]=sheet;out[2]=.3*cover;out[3]=cover;
        }
        /** The barrancos: six to a dozen big radial valleys, the zero lines of a noise read round the cone and slowly along
         *  it, so each wanders and a few join; nothing on the summit or out on the apron. */
        private double barrancos(double dx,double dz,double t,double top) {
            if(barranco<=0) return 0;
            double weight=Noise.smooth(Noise.clamp((t-top)/.18,0,1))*(1-Noise.smooth(Noise.clamp((t-.92)/.3,0,1)));
            if(weight<=0) return 0;
            // The wander is read along the LOG of the radius, so a valley turns off the radius by a bounded angle wherever it
            // is: read along the radius itself, a bend of the same angle carried the valley further round the cone the
            // further out it was, and on the lower flank and apron the valleys curved into arcs that read as rings round it.
            double lt=Math.log(t);
            double theta=Math.atan2(dz,dx)+.1*Noise.value(e.seed()^0x71L,lt*4,.3,.3);
            double a=(6+6*e.erosion())/(2*Math.PI*1.2),c=Math.cos(theta),s=Math.sin(theta);
            double n=Noise.value(e.seed()^0x72L,a*c+3,lt*.25,a*s+3);
            return barranco*H*weight*(1-Noise.smooth(Noise.clamp(Math.abs(n)/.3,0,1)))*(.5+.7*Math.min(1,t*1.4));
        }
        /** Radial gullies: the zero lines of noise read round the cone (so the pattern closes on itself) and along it (so a
         *  gully wanders, and ends or joins as the radius changes), two octaves, the finer only on the lower flank where
         *  more of them start. Nothing above {@code top} (the summit and crater) and nothing out on the apron. */
        private double gullies(double dx,double dz,double t,double top) {
            if(gully<=0) return 0;
            double weight=Noise.smooth(Noise.clamp((t-top)/.14,0,1))*(1-Noise.smooth(Noise.clamp((t-.8)/.32,0,1)));
            if(weight<=0) return 0;
            // Along the log of the radius, as the barrancos are: a bounded angle off the fall line at every radius.
            double lt=Math.log(t);
            double theta=Math.atan2(dz,dx)+.08*Noise.value(e.seed()^0x61L,lt*5,.5,.5);
            double a1=(e.kind()==Kind.CINDER?7:14+10*e.erosion())/(2*Math.PI),c=Math.cos(theta),s=Math.sin(theta);
            // Read slowly along the radius and fast round it: a gully runs down the fall line. Read at comparable rates the
            // zero lines wandered across the slope as often as down it and drew arcs round the cone.
            double n1=Noise.value(e.seed()^0x62L,a1*c+7,lt*.6,a1*s+7);
            double v1=1-Noise.smooth(Noise.clamp(Math.abs(n1)/.14,0,1));
            double a2=a1*2.3,n2=Noise.value(e.seed()^0x63L,a2*c+11,lt*.9,a2*s+11);
            double v2=(1-Noise.smooth(Noise.clamp(Math.abs(n2)/.10,0,1)))*Noise.smooth(Noise.clamp((t-.38)/.2,0,1));
            // Deeper where the flank is steep and the water has had the whole cone above to gather.
            return gully*H*weight*(v1+.5*v2)*(.6+.8*Math.min(1,t*1.6));
        }
        /** A flow's course at radius r: its lateral offset in blocks from the straight line down its bearing. Meanders at
         *  two scales from gradient noise (never a sine); a branch starts on its parent's course and drifts off it. */
        private double offset(Lobe l,double r) {
            double off=l.half()*l.wander()*(1.5*LavaFlow.gradient(l.seed()^0x0C1L,r/(.2*R)+3.1)+.55*LavaFlow.gradient(l.seed()^0x0C2L,r/(.06*R)+7.7));
            if(l.parent()>=0) {
                double r0=l.t0()*R;
                off=offset(lobes[l.parent()],r)+l.drift()*Math.max(0,r-r0)+off*Noise.smooth(Noise.clamp((r-r0)/(.15*R),0,1));
            }
            return off;
        }
        /** How deep inside a flow a column stands, as {q, grow}: q under 1 inside its lobed outline, grow 0 at its vent to 1
         *  at its front. */
        private double[] inside(Lobe l,double r,double theta,double rx,double rz) {
            double s=r/R;
            if(s<l.t0()-.12||s>l.t1()+.2) return null;
            double lateral=wrap(theta-l.bearing())*r-offset(l,r);
            double grow=Noise.clamp((s-l.t0())/Math.max(.05,l.t1()-l.t0()),0,1);
            // Narrow where it left the vent in its own channel, spreading as it slowed; lobed along its margins.
            double w=l.half()*(.38+.8*Noise.smooth(grow))*(1+.32*Noise.value(l.seed()^0x1L,rx/(1.3*l.half()),.5,rz/(1.3*l.half())));
            double front=l.t1()*R*(1+.05*Noise.value(l.seed()^0x2L,lateral/(1.2*l.half()),.5,.5));
            double q=Math.sqrt(sq(lateral/w)+sq(Math.max(0,r-front)/(.75*w))+sq(Math.max(0,l.t0()*R-r)/(.5*w)));
            return new double[]{q,grow,w};
        }
        /** The lava flows, each filling whatever gullies it crosses to the flank's own level and standing its thickness over
         *  it with a steep lobed margin, a leveed channel down its upper reach; exactly {@code gullied} outside every flow. */
        private double lobes(double dx,double dz,double t,double flank,double gullied) {
            if(lobes.length==0) return gullied;
            double r=Math.hypot(dx,dz),theta=Math.atan2(dz,dx),result=gullied;
            double rx=dx*.8-dz*.6,rz=dx*.6+dz*.8;
            for(var l:lobes) {
                double[] in=inside(l,r,theta,rx,rz);
                if(in==null||in[0]>1.3) continue;
                double q=in[0],grow=in[1];
                double thick=l.thick()*(.45+.55*grow);
                double raise=thick*Noise.smooth(Noise.clamp((1-q)/.3,0,1))-.4*thick*(1-grow)*Math.exp(-sq(q/.3));
                double fill=Noise.smooth(Noise.clamp((1.15-q)/.4,0,1));
                // VO-16b. The levees and the snout: the chilled margin stands a block over the flow it bounds (the outer one to two
                // blocks of each side), and the front's lip stands higher, a steep two to four block face.
                // The shoulder stands at the flow's full thickness from about a block in (the interior ramps up slowly, and under the
                // ramp the margin was lost), and the lip stands a block over it; the shoulder is gone by three and a bit blocks in,
                // leaving the flow's own surface (a channel between its levees where it is wide).
                double d=(1-q)*in[2],base=gullied+(flank-gullied)*fill;
                double shoulder=thick*Noise.smooth(Noise.clamp(d/1.2,0,1))*(1-Noise.smooth(Noise.clamp((d-2)/1.2,0,1)));
                double lip=this.lip?levee(d)*(LEVEE+SNOUT*Noise.smooth(Noise.clamp((grow-.75)/.25,0,1))):0;
                result=Math.max(result,base+Math.max(raise,shoulder+lip));
            }
            return result;
        }
        /** Where a column stands on this edifice, or null past its reach. */
        Place place(double bx,double bz,double[] s) {
            double dx=bx-e.x(),dz=bz-e.z();
            double rx=dx*.8-dz*.6,rz=dx*.6+dz*.8,f=1/(.8*R);long sd=e.seed();
            double wx=Noise.value(sd^0xA1L,rx*f,.3,rz*f)+.45*Noise.value(sd^0xA3L,rx*f*2.4,.7,rz*f*2.4);
            double wz=Noise.value(sd^0xA2L,rx*f,.3,rz*f)+.45*Noise.value(sd^0xA4L,rx*f*2.4,.7,rz*f*2.4);
            double ddx=dx+warp*R*wx,ddz=dz+warp*R*wz;
            double a=ddx*cos+ddz*sin,c=(-ddx*sin+ddz*cos)*invElong,t=Math.sqrt(a*a+c*c)/R;
            if(t>=e.reachShare()) return null;
            eval(bx,bz,s,true);
            double above=s[0];
            double cx=ddx-ox,cz=ddz-oz,r=Math.hypot(cx,cz);
            double rim=rc>0?rimRadius(cx,cz,e.kind()!=Kind.STRATO&&e.kind()!=Kind.CINDER&&e.kind()!=Kind.MAAR):0;
            boolean inCrater=rc>0&&e.summit()!=NONE&&r<rim;
            boolean onLobe=false;int lobeIndex=-1;
            if(lobes.length>0) {
                // Read in the same frame the form is drawn in: lobes() takes the displaced position.
                double rr=Math.hypot(ddx,ddz),theta=Math.atan2(ddz,ddx),lx=ddx*.8-ddz*.6,lz=ddx*.6+ddz*.8;
                for(int i=0;i<lobes.length;i++) {
                    double[] in=inside(lobes[i],rr,theta,lx,lz);
                    if(in!=null&&in[0]<.92) {onLobe=true;lobeIndex=i;break;}
                }
            }
            Part part=switch(e.kind()) {
                case CALDERA -> inCrater?(r<rim*.84?Part.CALDERA_FLOOR:Part.CALDERA_WALL):t<.5?Part.SUMMIT:t<1?Part.FLANK:Part.APRON;
                case STRATO,SHIELD -> inCrater?Part.CRATER:onLobe&&e.youth()>.4?Part.LOBE:t<(e.kind()==Kind.SHIELD?.35:.42)?Part.SUMMIT:t<1?Part.FLANK:Part.APRON;
                case CINDER,DOME -> Part.CONE;
                case MAAR -> inCrater?Part.CRATER:Part.CONE;
                case FIELD -> Part.FIELD;
            };
            if(e.kind()==Kind.CINDER&&above<.8||e.kind()==Kind.DOME&&above<.8||e.kind()==Kind.MAAR&&part!=Part.CRATER&&above<.8) return null;
            if(e.kind()==Kind.FIELD&&s[0]<.8) return null;
            return new Place(e,t,part,above,onLobe,rim,lobeIndex,s[1]);
        }
    }
    private static double sq(double v) {return v*v;}
    /** VO-16b. How high a flow's margin stands over the flow itself on its sides (blocks), and how much higher still at the front. */
    public static final double LEVEE=1.0,SNOUT=2.0;
    /** The levee profile at {@code inside} blocks in from a flow's outline: nothing outside, full height from one to two blocks in,
     *  gone by three and a bit (the outer one to two blocks stand a block high). */
    public static double levee(double inside) {
        return Noise.smooth(Noise.clamp(inside,0,1))*(1-Noise.smooth(Noise.clamp((inside-2)/1.2,0,1)));
    }
    static double wrap(double a) {return a-2*Math.PI*Math.floor((a+Math.PI)/(2*Math.PI));}

    /** The lava flows of an edifice, from its record alone: more and fresher the younger it is, each down its own bearing,
     *  some splitting where they slowed. */
    static Lobe[] lobes(Edifice e) {
        long s=e.seed()^0x10BEL;
        int n=switch(e.kind()) {
            case STRATO -> (int)Math.round(1+4*e.youth());
            case CALDERA -> (int)Math.round(1.6*e.youth());
            case SHIELD -> (int)Math.round(2+6*e.youth());
            case CINDER -> e.summit()==BREACHED?1:0;
            case FIELD,DOME,MAAR -> 0;
        };
        var out=new ArrayList<Lobe>();
        for(int i=0;i<n;i++) {
            long ls=Noise.mix(s^(i+1)*0x9E3779B97F4A7C15L);
            if(e.kind()==Kind.CINDER) {
                // The flow that breached the cone runs out of the breach and onto the plain.
                double half=e.radius()*(.2+.12*Noise.unit(ls^2));
                out.add(new Lobe(e.breachBearing(),.45,1.9+1.4*Noise.unit(ls^3),half,Math.max(1.5,e.height()*(.06+.05*Noise.unit(ls^4))),.9,ls,-1,0));
                continue;
            }
            double bearing=2*Math.PI*Noise.unit(ls^1);
            // Vents on the upper flank or at the summit, flows running out a third of the flank to past its foot.
            double t0=(e.kind()==Kind.SHIELD?.06:.14)+.3*Noise.unit(ls^2);
            double t1=Math.min(e.kind()==Kind.SHIELD?1.1:1.12,t0+.28+.55*Noise.unit(ls^3));
            double half=e.radius()*(e.kind()==Kind.SHIELD?.03+.045*Noise.unit(ls^5):.028+.03*Noise.unit(ls^5));
            // Silicic lava is stiff and stands thick; basalt runs out thin.
            double thick=(e.kind()==Kind.SHIELD?2.5:4)+(e.silica()*16+4)*Noise.unit(ls^4);
            int index=out.size();
            out.add(new Lobe(bearing,t0,t1,Math.max(9,half),thick,.8+1.2*Noise.unit(ls^6),ls,-1,0));
            // Where the front slowed it split: a branch leaves part way down and drifts off to one side.
            if(Noise.unit(ls^7)<.45&&t1-t0>.35) {
                double tb=t0+(t1-t0)*(.35+.3*Noise.unit(ls^8));
                double drift=(Noise.unit(ls^9)<.5?-1:1)*(.18+.2*Noise.unit(ls^10));
                out.add(new Lobe(bearing,tb,Math.min(t1+.08,tb+(t1-tb)*(.6+.5*Noise.unit(ls^11))),Math.max(8,half*.8),thick*.85,
                        .7+.8*Noise.unit(ls^12),Noise.mix(ls^0xB2L),index,drift));
            }
        }
        return out.toArray(new Lobe[0]);
    }

    // ------------------------------------------------------------------------------------------------------------------
    // Siting.

    /** Where a candidate stands and what it would be. */
    private record Candidate(int cell,int face,double x,double z,double priority) {}

    /** Sites every edifice from the plates and the coarse fields as they stand once the plate landforms are applied, before
     *  the regional relief, erosion and drainage. {@code height} is the coarse height at that point. */
    static Volcanoes site(long seed,PlanetConfig config,PlanetGrid grid,PlateSystem plates,float[] height,float[] continental,
                          float[] age,float[] uplift,byte[] boundary,short[] structuralEdge) {
        var siting=new Siting(seed,config,grid,plates,height,continental,age,uplift,boundary,structuralEdge);
        return new Volcanoes(grid,seed,siting.run(),siting.census());
    }

    private static final class Siting {
        final long seed;final PlanetConfig config;final PlanetGrid grid;final PlateSystem plates;
        final float[] height,continental,age,uplift;final byte[] boundary;final short[] structuralEdge;
        final int sea;final double s,cw,half,scale;
        final List<Edifice> placed=new ArrayList<>();
        final Map<Long,List<Integer>> bins=new HashMap<>();
        final double bin;
        int[] counts=new int[Kind.values().length];
        int arcsTried,arcsRefusedRoom,arcsRefusedSea,chainsFound;
        Siting(long seed,PlanetConfig config,PlanetGrid grid,PlateSystem plates,float[] height,float[] continental,float[] age,
               float[] uplift,byte[] boundary,short[] structuralEdge) {
            this.seed=seed;this.config=config;this.grid=grid;this.plates=plates;this.height=height;this.continental=continental;
            this.age=age;this.uplift=uplift;this.boundary=boundary;this.structuralEdge=structuralEdge;
            sea=config.seaLevel();s=plates.seamMetres();cw=config.cellWidth();half=config.side()/2.;
            // Edifices grow with the planet, but far slower than its plates do: a volcano is a mountain a player looks at,
            // and the ceiling caps its height whatever the preset.
            scale=Noise.clamp(Math.pow(cw/128,.35),.72,1.6);
            // VO-14: edifices are half as wide, so the neighbour search bins are cut by .71 (not .5: twice the edifices at a
            // quarter of the area each).
            bin=4000*scale*.71;
        }
        double field(long salt,int face,double u,double v,double wavelength) {
            return RegionalTerrain.field(seed^SALT^salt,config,face,u,v,wavelength);
        }
        /** How wet the country is before any barrier, as the model's regional moisture has it: the climate is derived later
         *  than this runs, and a crater lake or a gullied flank wants the rain the region gets, not the lift of a cone. */
        double wet(int face,double u,double v,double continental) {
            return .52+.30*PlanetModel.fieldNoise(config,seed+31,face,u,v,3.2)+.12*(1-continental);
        }
        List<Edifice> run() {
            arcs();
            calderas();
            shields();
            rifts();
            flankCones();
            types();
            // Renumber in order: majors, fields, cones, so an id is an index.
            var out=new ArrayList<Edifice>();
            for(var e:placed) out.add(renumber(e,out.size()));
            for(var e:out) counts[e.kind().ordinal()]++;
            return out;
        }
        String census() {
            return String.format(Locale.ROOT,"%d stratovolcanoes, %d calderas, %d shields in %d hotspot chains, %d cinder cones, %d lava fields, "
                            +"%d lava domes, %d maars; arc sites tried %d (refused %d for room under the ceiling, %d too deep in the sea); continental arc %s, island arc %s",
                    counts[Kind.STRATO.ordinal()],counts[Kind.CALDERA.ordinal()],counts[Kind.SHIELD.ordinal()],chainsFound,
                    counts[Kind.CINDER.ordinal()],counts[Kind.FIELD.ordinal()],counts[Kind.DOME.ordinal()],counts[Kind.MAAR.ordinal()],arcsTried,arcsRefusedRoom,arcsRefusedSea,
                    Arrays.toString(arcStats[0]),Arrays.toString(arcStats[1]))+"; rifts "+Arrays.toString(riftStats);
        }
        Edifice renumber(Edifice e,int id) {
            return new Edifice(id,e.kind(),e.setting(),e.face(),e.x(),e.z(),e.radius(),e.height(),e.base(),e.profile(),e.elongation(),
                    e.bearing(),e.crater(),e.craterDepth(),e.summit(),e.breachBearing(),e.silica(),e.youth(),e.erosion(),e.lake(),
                    e.group(),e.order(),e.fromBoundary(),e.seed());
        }
        long key(double x,double z) {return (long)Math.floor(x/bin)<<32^((long)Math.floor(z/bin)&0xFFFFFFFFL);}
        void add(Edifice e) {
            placed.add(e);
            bins.computeIfAbsent(key(e.x(),e.z()),k->new ArrayList<>()).add(placed.size()-1);
        }
        /** The least distance from (x, z) to any placed edifice's edge, as a share: below 1 it stands inside {@code gap}
         *  times the two radii of some placed edifice. */
        boolean crowded(double x,double z,double radius,double gap,boolean majorsOnly) {
            return crowded(x,z,radius,gap,majorsOnly,0);
        }
        boolean crowded(double x,double z,double radius,double gap,boolean majorsOnly,int exceptions) {
            int reach=(int)Math.ceil((radius*gap+LARGEST_RADIUS*gap)/bin)+1;
            long bx=(long)Math.floor(x/bin),bz=(long)Math.floor(z/bin);
            for(long dz=-reach;dz<=reach;dz++) for(long dx=-reach;dx<=reach;dx++) {
                var list=bins.get((bx+dx)<<32^((bz+dz)&0xFFFFFFFFL));
                if(list==null) continue;
                for(int i:list) {
                    var o=placed.get(i);
                    if(majorsOnly&&!o.major()) continue;
                    double distance=Math.hypot(o.x()-x,o.z()-z),limit=(o.radius()+radius)*gap;
                    if(distance<limit&&(exceptions--<=0||distance<.55*limit)) return true;
                }
            }
            return false;
        }
        /** Whether a form of this reach stays on its face, clear of the edge by a few cells, and inside a bounded planet's
         *  ocean buffer: across a face or wrap seam grid distance stops meaning distance. */
        boolean inside(int face,double x,double z,double reach) {
            var p=grid.facePoint(x,z);
            if(p.face()!=face) return false;
            double margin=reach+4*cw,lx=(p.u()+1)*half,lz=(p.v()+1)*half;
            if(lx<margin||lz<margin||lx>config.side()-margin||lz>config.side()-margin) return false;
            return config.topology()!=PlanetConfig.Topology.BOUNDED||Math.max(Math.abs(p.u()),Math.abs(p.v()))<.88;
        }
        /** The highest coarse ground within {@code radius} of a point: what an edifice's summit must clear the ceiling from. */
        double highest(int face,double x,double z,double radius) {
            int cell=grid.cellAt(x,z),r=(int)Math.ceil(radius/cw);double best=height[cell];
            int cx=grid.x(cell),cz=grid.z(cell);
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) if(dx*dx+dz*dz<=r*r) best=Math.max(best,height[grid.index(face,cx+dx,cz+dz)]);
            return best;
        }
        /** The range of the coarse ground within {@code radius} of a point, in metres. */
        double relief(int face,double x,double z,double radius) {
            int cell=grid.cellAt(x,z),r=Math.max(1,(int)Math.ceil(radius/cw));double lo=height[cell],hi=lo;
            int cx=grid.x(cell),cz=grid.z(cell);
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) if(dx*dx+dz*dz<=r*r) {
                double h=height[grid.index(face,cx+dx,cz+dz)];lo=Math.min(lo,h);hi=Math.max(hi,h);
            }
            return hi-lo;
        }
        /** VC-1. The range of the coarse ground within {@code radius} of a point after a least-squares plane is taken out, in
         *  metres: a crest's slope is not a gorge. The disc is symmetric about the cell, so the plane's slopes separate. */
        double detrendedRelief(int face,double x,double z,double radius) {
            int cell=grid.cellAt(x,z),r=Math.max(1,(int)Math.ceil(radius/cw));
            int cx=grid.x(cell),cz=grid.z(cell);
            double sum=0,sxh=0,szh=0,sxx=0,szz=0;int n=0;
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) if(dx*dx+dz*dz<=r*r) {
                double h=height[grid.index(face,cx+dx,cz+dz)];
                sum+=h;sxh+=h*dx;szh+=h*dz;sxx+=dx*dx;szz+=dz*dz;n++;
            }
            double mean=sum/n,bx=sxx>0?sxh/sxx:0,bz=szz>0?szh/szz:0,lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) if(dx*dx+dz*dz<=r*r) {
                double res=height[grid.index(face,cx+dx,cz+dz)]-(mean+bx*dx+bz*dz);
                lo=Math.min(lo,res);hi=Math.max(hi,res);
            }
            return hi-lo;
        }
        /** Signed metres from an edge's bisector at a warped point, positive on plate a's side, as TectonicLandforms reads it. */
        double across(Vec3 p,PlateSystem.Plate a,PlateSystem.Plate b) {
            return ArcRanges.across(plates,half,p,a,b);
        }
        /** The strike of an edge in block space: square to the line between the two plate centres. */
        double strike(PlateSystem.Plate a,PlateSystem.Plate b) {
            double nx=plates.delta(b.center().x()-a.center().x()),nz=plates.delta(b.center().z()-a.center().z());
            return Math.atan2(nx,-nz);
        }
        static double soft(double value,double cap) {return 1/Math.sqrt(Math.sqrt(1/Math.pow(value,4)+1/Math.pow(cap,4)));}

        // ---- arcs ----
        /** Per arc kind (0 ocean under continent, 1 ocean under ocean), how many cells were convergent, fell outside the
         *  front, fell in a silent segment, missed an island, and of the candidates how many were refused for the sea, the
         *  ceiling, crowding or a face edge, and placed. Index 10 (VC-1) counts the candidates refused for relief. */
        final int[][] arcStats=new int[2][11];
        /** The most arc edifices this planet holds: on a small planet, its land at {@link #LAND_PER_MAJOR} a major less a
         *  shield for each hotspot chain it carries (a short chain is one shield), and at least one; elsewhere no bound. */
        int arcBudget() {
            if(PlateSystem.areaShare(config)>=1) return Integer.MAX_VALUE;
            long land=0;for(float h:height) if(h>sea) land++;
            double km2=land*cw*cw/1e6;
            var chains=new HashSet<Integer>();for(var h:plates.hotspots()) chains.add(h.chain());
            return Math.max(1,(int)Math.round(km2/LAND_PER_MAJOR)-chains.size());
        }
        ArcRanges ranges;
        void arcs() {
            ranges=ArcRanges.build(config,grid,plates,uplift,boundary,structuralEdge);
            var candidates=new ArrayList<Candidate>();
            for(int i=0;i<grid.count;i++) {
                if(boundary[i]!=PlateSystem.Boundary.CONVERGENT.ordinal()) continue;
                int edge=structuralEdge[i];var e=plates.edges().get(edge);
                var a=plates.plates().get(e.a());var b=plates.plates().get(e.b());
                if(a.continental()&&b.continental()) continue;
                double activity=Math.min(1,Math.abs(e.convergence()));
                if(activity<MIN_ACTIVITY) continue;
                int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
                Vec3 p=plates.warped(face,u,v);
                boolean ocean=!(a.continental()||b.continental());
                int[] stats=arcStats[ocean?1:0];stats[0]++;
                // VC-1. The cones stand on the high half of the arc's range, not a set distance behind it; the threshold wanders
                // along strike, as a real chain's crest line does.
                double share=ranges.share(i);
                if(share<CREST_SHARE+CREST_WANDER*field(0x71L,face,u,v,10*s)) {stats[1]++;continue;}
                // A segmented arc: where the slab runs flat nothing melts, and the arc falls silent for a stretch.
                double scale=Math.max(14*s,40*cw);
                if(field(0x72L,face,u,v,scale)<-.18||field(0x72FL,face,u,v,scale/3)<-.35) {stats[2]++;continue;}
                double priority=activity*(share-.5)/.5*(.75+.5*Noise.unit(seed^SALT^i*0x9E3779B97F4A7C15L));
                if(ocean) {
                    // On the island arc, the islands the potential already raised are the volcanoes: prefer their peaks.
                    Vec3 normal=b.center().add(a.center().scale(-1)).normalized();
                    double along=(-p.x()*normal.z()+p.z()*normal.x())/plates.spacing();
                    double islands=Math.pow(.5+.5*Math.cos(along*18+Noise.unit(a.seed()^b.seed())*9),2);
                    if(islands<.55) {stats[3]++;continue;}
                    priority*=.4+islands;
                }
                long cs=Noise.mix(seed^SALT^i*0xC2B2AE3D27D4EB4FL);
                double[] block=grid.block(face,grid.x(i)+Noise.unit(cs^1)-.5,grid.z(i)+Noise.unit(cs^2)-.5);
                // The local across-strike direction follows the signed distance to the overriding plate.
                double dx=ranges.toArc(grid.index(face,grid.x(i)+1,grid.z(i)))-ranges.toArc(grid.index(face,grid.x(i)-1,grid.z(i)));
                double dz=ranges.toArc(grid.index(face,grid.x(i),grid.z(i)+1))-ranges.toArc(grid.index(face,grid.x(i),grid.z(i)-1));
                double norm=Math.hypot(dx,dz);
                int site=i;
                if(Double.isFinite(norm)&&norm>0) {
                    double push=(2*Noise.unit(cs^3)-1)*.35*s/norm;
                    double x=block[0]+dx*push,z=block[1]+dz*push;
                    int moved=grid.cellAt(x,z);
                    if(grid.face(moved)==face&&structuralEdge[moved]==edge&&ranges.share(moved)>=Math.max(.5,
                            CREST_SHARE+CREST_WANDER*field(0x71L,face,grid.u(moved),grid.v(moved),10*s))) {
                        block[0]=x;block[1]=z;site=moved;
                    }
                }
                candidates.add(new Candidate(site,face,block[0],block[1],priority));
            }
            candidates.sort(Comparator.comparingDouble(Candidate::priority).reversed().thenComparingInt(Candidate::cell));
            // On a small planet the few arc volcanoes it holds stand further apart, so they spread along its arcs rather than
            // bunching on the first, and the continental arcs come first: a cone on the continent is one a player walks to,
            // and its thick crust is what makes the silicic magma a caldera and an obsidian flow need.
            int budget=arcBudget(),made=0;
            double spread=Math.max(1,Math.pow(PlateSystem.areaShare(config),-.25));
            if(budget<Integer.MAX_VALUE) candidates.sort(Comparator.comparingInt((Candidate c)->{
                var e=plates.edges().get(structuralEdge[c.cell()]);
                return plates.plates().get(e.a()).continental()||plates.plates().get(e.b()).continental()?0:1;
            }).thenComparing(Comparator.comparingDouble(Candidate::priority).reversed()).thenComparingInt(Candidate::cell));
            for(var c:candidates) {
                if(made>=budget) break;
                arcsTried++;
                var e=plates.edges().get(structuralEdge[c.cell()]);
                int[] stats=arcStats[plates.plates().get(e.a()).continental()||plates.plates().get(e.b()).continental()?0:1];
                stats[4]++;
                var edifice=arc(c,stats);
                if(edifice==null) continue;
                // Separate cones with lowland between them: spaced by their own size, the spacing itself drifting along the arc.
                double gap=spread*(ARC_GAP+.45*(.5+.5*field(0x73L,c.face(),grid.u(c.cell()),grid.v(c.cell()),Math.max(8*s,30*cw))));
                double h=Noise.unit(edifice.seed()^0x73AL);
                double localGap=.75+.9*h*h;
                if(budget==Integer.MAX_VALUE) {
                    double stretch=field(0x73CL,c.face(),grid.u(c.cell()),grid.v(c.cell()),Math.max(2*s,8*cw));
                    localGap*=Noise.clamp(1.12+1.25*stretch,.8,1.95);
                }
                gap*=localGap;
                // A land-area budget already caps the number of cones on a small planet.
                // Without that cap, allow pairs only on faces at least 32 km wide.
                boolean roomForPairs=budget<Integer.MAX_VALUE||config.side()>=32_768;
                int close=roomForPairs&&Noise.unit(edifice.seed()^0x73BL)<.25?1:0;
                if(crowded(edifice.x(),edifice.z(),edifice.radius(),gap,false,close)) {stats[7]++;continue;}
                if(!inside(c.face(),edifice.x(),edifice.z(),edifice.reach())) {stats[8]++;continue;}
                stats[9]++;made++;
                add(edifice);
            }
        }
        Edifice arc(Candidate c,int[] stats) {
            int i=c.cell(),face=c.face();double u=grid.u(i),v=grid.v(i);
            int edge=structuralEdge[i];var e=plates.edges().get(edge);
            var a=plates.plates().get(e.a());var b=plates.plates().get(e.b());
            boolean ocean=!(a.continental()||b.continental());
            var over=ocean?(a.age()<b.age()?a:b):(a.continental()?a:b);
            var under=over==a?b:a;
            double activity=Math.min(1,Math.abs(e.convergence()));
            long es=Noise.mix(seed^SALT^0xA5CL^i*0x9E3779B97F4A7C15L);
            // Silica rises with the thickness of the crust the magma crosses: an Andean arc is andesite and dacite, an
            // oceanic one basaltic andesite.
            double silica=ocean?.1+.12*(.5+.5*field(0x74L,face,u,v,6*s)):Noise.clamp((over.thickness()-30)/35,0,1)*(.8+.2*(.5+.5*field(0x74L,face,u,v,6*s)));
            // Magma supply: the convergence rate and a slow field along the arc (the slab's own water, which varies).
            double supply=activity*(.75+.5*(.5+.5*field(0x75L,face,u,v,Math.max(9*s,24*cw))));
            double youth=Noise.clamp(.2+.5*activity+.45*field(0x76L,face,u,v,Math.max(5*s,16*cw)),0,1);
            double wet=wet(face,u,v,continental[i]);
            // VO-14 size A: the radius is drawn from the edifice's size class, the height follows the cone's slope. How much
            // magma there is moves a stratovolcano inside its class, not between classes.
            // A per-seed term (+-.03) is the larger part of the spread, so two cones of one radius still differ in height
            // (the silica and youth terms alone left most of them at the band's ends, and the R168 stamp rule failed).
            double slope=Noise.clamp(.325+.03*(silica-.5)+.015*(youth-.5)+.06*(Noise.unit(es^0x51C0EL)-.5),STRATO_SLOPE[0],STRATO_SLOPE[1]);
            double radius=SizeClass.of(es).radius(STRATO_RADIUS,.6*Noise.unit(es^0x5A1L)+.4*Math.min(1,supply/1.2));
            double h=radius*slope;
            double base=height[i];
            if(base<sea-(ocean?140:60)) {arcsRefusedSea++;stats[5]++;return null;}
            // Not astride a gorge or a coastal range: a cone grows on ground it can bury, and one laid across a deep inlet or
            // a range front reads as a mountain with a crater drawn on it.
            // VC-1: judged by the residual of a plane fit, so a range's own slope is not a gorge.
            if(detrendedRelief(face,c.x(),c.z(),radius*.45)>.7*h+50) {stats[10]++;return null;}
            double room=PlanetModel.MAX_TERRAIN_Y-HEADROOM-highest(face,c.x(),c.z(),radius*.5);
            if(room<70) {arcsRefusedRoom++;stats[6]++;return null;}
            h=soft(h,room);
            // An island arc volcano still has to reach the surface to be one.
            if(ocean&&base+.85*h<sea+12) {arcsRefusedSea++;stats[5]++;return null;}
            radius=h/slope;
            // Concave: 2.9 to 3.8, steeper topped the more silicic and viscous the lava (flankStrato).
            double profile=2.9+.9*silica;
            double strike=strike(a,b);
            double bearing=strike+.5*field(0x77L,face,u,v,3*radius);
            double elongation=.74+.26*(.5+.5*field(0x78L,face,u,v,2*radius));
            double crater=radius*(.055+.035*silica)*(.85+.3*(.5+.5*field(0x79L,face,u,v,radius)));
            double depth=Math.min(.2*h,.75*crater)*(.6+.4*youth);
            int summit=OPEN;
            if(youth>.62&&silica>.45&&Noise.unit(es^3)<.35) summit=DOME;
            else if(youth>.5&&Noise.unit(es^4)<.24) summit=BREACHED;
            // VO-18 (2.4). One young stratovolcano in six holds a lava lake in its crater.
            else if(youth>=LAVA_LAKE_YOUTH_STRATO&&Noise.unit(es^0x1AFAL)<LAVA_LAKE_SHARE_STRATO) summit=LAVA_LAKE;
            // A sector collapse opens toward the trench side more often than not: the cone is built out over the forearc.
            Vec3 toward=under.center().add(over.center().scale(-1));
            double seaward=Math.atan2(plates.delta(toward.z()),plates.delta(toward.x()));
            double breachBearing=seaward+(Noise.unit(es^5)-.5)*2.2;
            double erosion=Noise.clamp((1-youth)*(.35+.65*Noise.clamp((wet-.3)/.5,0,1)),0,1);
            // VO-18 (2.4). Any open crater of a middle-aged cone in country wetter than .5 holds an acid lake (youth .45 to .85) as well as the
            // old wet one.
            boolean lake=summit==OPEN&&(wet>.6&&youth<.62||wet>ACID_WET&&youth>=ACID_YOUTH[0]&&youth<=ACID_YOUTH[1]);
            Vec3 p=plates.warped(face,u,v);
            double from=Math.abs(across(p,a,b));
            return new Edifice(-1,Kind.STRATO,ocean?Setting.ISLAND_ARC:Setting.ARC,face,c.x(),c.z(),radius,h,base,profile,elongation,bearing,
                    crater,depth,summit,breachBearing,silica,youth,erosion,lake,edge,0,from,es);
        }
        // ---- calderas ----
        void calderas() {
            // Each arc's largest silicic edifice, and any planet-wide in the top eighth by volume, collapses.
            var byGroup=new HashMap<Integer,Integer>();
            var volumes=new ArrayList<Double>();
            for(int i=0;i<placed.size();i++) {
                var e=placed.get(i);if(e.kind()!=Kind.STRATO) continue;
                double vol=e.height()*e.radius()*e.radius();volumes.add(vol);
                byGroup.merge(e.group(),i,(x,y)->volume(placed.get(x))>=volume(placed.get(y))?x:y);
            }
            volumes.sort(null);
            double top=volumes.isEmpty()?Double.POSITIVE_INFINITY:volumes.get((int)Math.floor(volumes.size()*.875));
            for(int i=0;i<placed.size();i++) {
                var e=placed.get(i);if(e.kind()!=Kind.STRATO) continue;
                boolean largest=byGroup.get(e.group())==i;
                double chance=e.setting()==Setting.ISLAND_ARC?(largest?.3:0):(largest&&e.silica()>.35?.6:volume(e)>=top&&e.silica()>.4?.45:0);
                if(Noise.unit(e.seed()^0xCA1DL)>=chance) continue;

                if(e.radius()<CALDERA_RADIUS[0]) continue;
                double radius=Math.min(e.radius(),CALDERA_RADIUS[1]);
                double wet=wet(e.face(),grid.facePoint(e.x(),e.z()).u(),grid.facePoint(e.x(),e.z()).v(),1-e.silica()*.2);
                double crater=radius*(.24+.14*Noise.unit(e.seed()^0xCA2L));
                double h=e.height()*.9*(radius/e.radius());
                // The stump the collapse left is gentler than the cone was: the steep upper cone is what fell in.
                double profile=e.profile()-1.4;
                double rimH=h*Math.pow(1-crater/radius,profile);
                double depth=rimH*(.55+.25*Noise.unit(e.seed()^0xCA3L));
                boolean lake=wet>.42;
                int summit=lake?(Noise.unit(e.seed()^0xCA4L)<.45?LAKE_CONE:OPEN):(Noise.unit(e.seed()^0xCA5L)<.55?RESURGENT:OPEN);
                placed.set(i,new Edifice(e.id(),Kind.CALDERA,e.setting(),e.face(),e.x(),e.z(),radius,h,e.base(),profile,
                        Math.max(.82,e.elongation()),e.bearing(),crater,depth,summit,e.breachBearing(),Math.max(e.silica(),.5),
                        e.youth()*.8,e.erosion(),lake,e.group(),e.order(),e.fromBoundary(),e.seed()));
            }
        }
        static double volume(Edifice e) {return e.height()*e.radius()*e.radius();}
        // ---- hotspots ----
        void shields() {
            var chains=new TreeMap<Integer,List<PlateSystem.Hotspot>>();
            for(var h:plates.hotspots()) chains.computeIfAbsent(h.chain(),k->new ArrayList<>()).add(h);
            double gapBlocks=plates.spacing()*.105*half;
            for(var chain:chains.values()) {
                chain.sort(Comparator.comparingInt(PlateSystem.Hotspot::age));
                boolean any=false;
                for(var hot:chain) {
                    var found=locate(hot.centre());
                    if(found==null) continue;
                    int cell=grid.cellAt(found[0],found[1]),face=grid.face(cell);
                    double u=grid.u(cell),v=grid.v(cell);
                    int order=hot.age();
                    long es=Noise.mix(seed^SALT^0x5E1DL^(hot.chain()*31L+order)*0x9E3779B97F4A7C15L);
                    double youth=switch(order) {case 0->1;case 1->.7;case 2->.38;case 3->.14;default->0;};
                    double wet=wet(face,u,v,continental[cell]);
                    // Each edifice of a chain its own size: the plume's supply read at the chain's own spacing, so neighbours
                    // differ, and the old end lower. On a small planet the chain is short and its shields crowd into one
                    // island, so the radius is held to a few chain spacings and the height follows the slope.
                    double supply=.5+.5*field(0x81L,face,u,v,1.3*gapBlocks);
                    // VO-14 size A: the radius is drawn from the edifice's size class (and still held to the chain's own spacing,
                    // halved with it), the height is sqrt(.5) of what it was and the slope sqrt(2) steeper for it.
                    double h0=(130+150*supply)*HEIGHT_SHARE*(1-.17*order);
                    double slope=(.075+.05*(.5+.5*field(0x82L,face,u,v,1.1*gapBlocks)))/HEIGHT_SHARE;
                    double cap=.5*Math.max(2.3*gapBlocks,380*scale)*(.75+.5*(.5+.5*field(0x84L,face,u,v,.9*gapBlocks)));
                    double radius=Math.min(SizeClass.of(es).radius(SHIELD_RADIUS,Noise.unit(es^0x5A1L)),cap);
                    double h=Math.min(h0,radius*slope*1.25);
                    double base=height[cell];
                    double room=PlanetModel.MAX_TERRAIN_Y-HEADROOM-highest(face,found[0],found[1],radius*.4);
                    if(room<40) continue;
                    h=soft(h,room);
                    // The old end of the chain has subsided: the edifice ends a reef's depth under the sea, or deeper.
                    if(order>=3) {
                        double drowned=sea-(order==3?10+14*Noise.unit(es^7):38+50*Noise.unit(es^8))-base;
                        if(drowned>20) h=Math.min(h,drowned);
                    }
                    if(!inside(face,found[0],found[1],radius*SHIELD_REACH)) continue;
                    // A member standing within most of a radius of a kept one is not a separate volcano but the same one's
                    // flank: on a small planet a whole chain spans a kilometre, and five summits on one island read as a
                    // lumpy dome, not a chain (and at half a radius SMALL stood a major edifice on every 5 km2 of its land).
                    boolean distinct=true;
                    for(var o:placed) if(o.kind()==Kind.SHIELD&&o.group()==hot.chain()
                            &&Math.hypot(o.x()-found[0],o.z()-found[1])<CHAIN_DISTINCT*Math.max(o.radius(),radius)) {distinct=false;break;}
                    if(!distinct) continue;
                    double bearing=Math.atan2(chainDirection(chain)[1],chainDirection(chain)[0])+(Noise.unit(es^1)-.5)*.8;
                    double elongation=.68+.2*Noise.unit(es^2);
                    double profile=1.25+.5*(.5+.5*field(0x83L,face,u,v,2*radius));
                    double crater=order<=1?radius*(.06+.05*Noise.unit(es^3)):0;
                    double depth=order==0?22+30*Noise.unit(es^4):order==1?12+14*Noise.unit(es^4):0;
                    int summit=order==0?(Noise.unit(es^5)<.4&&youth>=LAVA_LAKE_YOUTH_SHIELD?LAVA_LAKE:PIT):order==1?PIT:NONE;
                    double erosion=Noise.clamp(order/4.*(.4+.6*Noise.clamp((wet-.3)/.5,0,1))+.1,0,1);
                    add(new Edifice(-1,Kind.SHIELD,Setting.HOTSPOT,face,found[0],found[1],radius,h,base,profile,elongation,bearing,
                            crater,depth,summit,bearing,.08,youth,erosion,false,hot.chain(),order,
                            order*gapBlocks,es));
                    any=true;
                }
                if(any) chainsFound++;
            }
        }
        /** The block position whose warped point is the given one, found by searching round its unwarped estimate and then
         *  refining; null if none lies near enough (a plume the warp carried off the planet). */
        double[] locate(Vec3 target) {
            int n=grid.n;
            if(config.topology()==PlanetConfig.Topology.CUBE) {
                // On the sphere: the nearest warped cell among those whose own direction lies within the warp's reach of the
                // plume, to a cell (no refinement across a face's projection; the cube is set aside, R226).
                Vec3 unit=target.normalized();double limit=Math.cos(Math.min(1.2,plates.spacing()*.7)),best=Double.POSITIVE_INFINITY;int at=-1;
                for(int i=0;i<grid.count;i++) {
                    if(CubeProjection.direction(grid.face(i),grid.u(i),grid.v(i)).dot(unit)<limit) continue;
                    double d=plates.distanceSquared(plates.warped(grid.face(i),grid.u(i),grid.v(i)),target);
                    if(d<best) {best=d;at=i;}
                }
                if(at<0||best>sq(4.0/n)) return null;
                return grid.block(grid.face(at),grid.x(at),grid.z(at));
            }
            double reach=.55*plates.spacing()*n/2+2;
            int cx=(int)Math.floor((target.x()+1)*.5*n),cz=(int)Math.floor((target.z()+1)*.5*n);
            double best=Double.POSITIVE_INFINITY;double bu=0,bv=0;
            int r=(int)Math.ceil(reach);
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
                int x=cx+dx,z=cz+dz;
                if(config.topology()==PlanetConfig.Topology.BOUNDED&&(x<0||z<0||x>=n||z>=n)) continue;
                double u=2*(x+.5)/n-1,v=2*(z+.5)/n-1;
                double d=plates.distanceSquared(plates.warped(0,u,v),target);
                if(d<best) {best=d;bu=u;bv=v;}
            }
            // Newton on the warp's own Jacobian, a few steps, to the sub-cell point.
            double step=1.0/n;
            for(int it=0;it<6;it++) {
                Vec3 w=plates.warped(0,bu,bv),wu=plates.warped(0,bu+step,bv),wv=plates.warped(0,bu,bv+step);
                double ex=plates.delta(target.x()-w.x()),ez=plates.delta(target.z()-w.z());
                double a=plates.delta(wu.x()-w.x())/step,b=plates.delta(wv.x()-w.x())/step,c=plates.delta(wu.z()-w.z())/step,d=plates.delta(wv.z()-w.z())/step;
                double det=a*d-b*c;if(Math.abs(det)<1e-9) break;
                double du=(d*ex-b*ez)/det,dv=(-c*ex+a*ez)/det;
                double lim=2.0/n;du=Noise.clamp(du,-lim,lim);dv=Noise.clamp(dv,-lim,lim);
                bu+=du;bv+=dv;
                if(Math.abs(du)+Math.abs(dv)<1e-7) break;
            }
            if(config.topology()==PlanetConfig.Topology.WRAPPED) {bu-=2*Math.floor((bu+1)/2);bv-=2*Math.floor((bv+1)/2);}
            if(Math.abs(bu)>=1||Math.abs(bv)>=1) return null;
            if(plates.distanceSquared(plates.warped(0,bu,bv),target)>sq(4.0/n)) return null;
            return new double[]{bu*half,bv*half};
        }
        /** The direction a chain runs downstream, from its plume to its oldest edifice, in block space. */
        double[] chainDirection(List<PlateSystem.Hotspot> chain) {
            var first=chain.getFirst().centre();var last=chain.getLast().centre();
            double dx=plates.delta(last.x()-first.x()),dz=plates.delta(last.z()-first.z()),l=Math.hypot(dx,dz);
            return l<1e-12?new double[]{1,0}:new double[]{dx/l,dz/l};
        }
        // ---- rifts ----
        /** Divergent cells, of them on land, between continents, active enough, on the rift floor, not silent; candidates;
         *  refused crowded, off the face; placed. */
        final int[] riftStats=new int[10];
        /** A rift lava field as sited, kept for {@link #types}: the monogenetic field it carries is drawn after everything else is
         *  placed, so no id and no random draw of the siting before it moves. */
        record RiftField(int face,double x,double z,double length,double width,double strike,double activity,int group,double from,long seed,int index) {}
        final List<RiftField> riftFields=new ArrayList<>();
        void rifts() {
            var candidates=new ArrayList<Candidate>();
            for(int i=0;i<grid.count;i++) {
                if(boundary[i]!=PlateSystem.Boundary.DIVERGENT.ordinal()) continue;
                riftStats[0]++;
                if(height[i]<=sea+4) continue;
                riftStats[1]++;
                var e=plates.edges().get(structuralEdge[i]);
                var a=plates.plates().get(e.a());var b=plates.plates().get(e.b());
                // Young crust pulled apart above the sea: a continental rift (Afar) or a ridge standing out of it (Iceland).
                // The same ground Geology makes volcanic, and for the same reason.
                if(age[i]>=RIFT_AGE) continue;
                riftStats[2]++;
                double activity=Math.min(1,Math.abs(e.convergence()));
                if(activity<.15) continue;
                riftStats[3]++;
                int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
                Vec3 p=plates.warped(face,u,v);
                double x=Math.abs(across(p,a,b)),floorHalf=Math.max(.45*s,2.5*cw)*1.6;
                if(x>floorHalf) continue;
                riftStats[4]++;
                if(field(0x91L,face,u,v,Math.max(12*s,40*cw))<.1) continue;
                riftStats[5]++;
                double priority=activity*(1-x/floorHalf)*(.75+.5*Noise.unit(seed^SALT^0x91L^i*0x9E3779B97F4A7C15L));
                long cs=Noise.mix(seed^SALT^0x92L^i*0xC2B2AE3D27D4EB4FL);
                double[] block=grid.block(face,grid.x(i)+Noise.unit(cs^1)-.5,grid.z(i)+Noise.unit(cs^2)-.5);
                candidates.add(new Candidate(i,face,block[0],block[1],priority));
            }
            candidates.sort(Comparator.comparingDouble(Candidate::priority).reversed().thenComparingInt(Candidate::cell));
            int fieldId=0;
            for(var c:candidates) {
                int i=c.cell(),face=c.face();double u=grid.u(i),v=grid.v(i);
                var e=plates.edges().get(structuralEdge[i]);
                var a=plates.plates().get(e.a());var b=plates.plates().get(e.b());
                double activity=Math.min(1,Math.abs(e.convergence()));
                double length=Math.min(FIELD_LENGTH_MAX,.5*(620+380*activity)*Math.min(scale,1.)*(.8+.4*(.5+.5*field(0x93L,face,u,v,Math.max(8*s,20*cw)))));
                double gap=2.2+1.2*(.5+.5*field(0x94L,face,u,v,Math.max(10*s,30*cw)));
                riftStats[6]++;
                if(crowded(c.x(),c.z(),length,gap,false)) {riftStats[7]++;continue;}
                if(!inside(face,c.x(),c.z(),length*FIELD_REACH+200)) {riftStats[8]++;continue;}
                riftStats[9]++;
                double strike=strike(a,b);
                long fs=Noise.mix(seed^SALT^0xF1E1DL^i*0x9E3779B97F4A7C15L);
                double width=length*(.36+.14*Noise.unit(fs^1));
                double thick=(4+7*activity)*Math.sqrt(scale)*HEIGHT_SHARE;
                Vec3 p=plates.warped(face,u,v);
                double from=Math.abs(across(p,a,b));
                int group=100000+fieldId++;
                // Which way the ground falls across the field, from the coarse height two cells either side: the way its
                // flows ran.
                int fx=grid.x(i),fz=grid.z(i);
                double gxh=height[grid.index(face,fx+2,fz)]-height[grid.index(face,fx-2,fz)],gzh=height[grid.index(face,fx,fz+2)]-height[grid.index(face,fx,fz-2)];
                double downhill=Math.hypot(gxh,gzh)<1e-3?strike+Math.PI/2:Math.atan2(-gzh,-gxh);
                add(new Edifice(-1,Kind.FIELD,Setting.RIFT,face,c.x(),c.z(),length,thick,height[i],1,width/length,strike,0,0,NONE,downhill,.05,
                        .6+.4*activity,.1,false,group,0,from,fs));
                cones(face,c.x(),c.z(),length,width,strike,activity,group,from,fs);
                riftFields.add(new RiftField(face,c.x(),c.z(),length,width,strike,activity,group,from,fs,fieldId-1));
            }
        }
        /** A field's fissure rows: one or two rows of spatter cones strung along a fissure, so close they join into a rampart with
         *  a row of vents in it. (The scattered en echelon cinder cones that used to stand here are gone with VO-13; the lava
         *  plain under them stays.) */
        void cones(int face,double cx,double cz,double length,double width,double strike,double activity,int group,double from,long fs) {
            var rng=new SplittableRandom(fs);
            // VO-13: the scattered cinder cones that stood here are gone, but their random draws stay, so the fissure rows below
            // keep the seeded places they had (the rift caves and lava tubes follow those rows). Nothing is added for them.
            double sc=Math.cos(strike),ss=Math.sin(strike);
            int rows=2+rng.nextInt(3),made=0,wanted=4+(int)Math.round(15*activity*(.6+.4*rng.nextDouble()));
            var local=new ArrayList<double[]>();// x, z, radius
            for(int row=0;row<rows&&made<wanted;row++) {
                double along0=(rng.nextDouble()*2-1)*length*.55,across0=(rng.nextDouble()*2-1)*width*.6;
                double turn=(rng.nextDouble()-.5)*.45,len=length*(.35+.55*rng.nextDouble());
                double rc=Math.cos(strike+turn),rs=Math.sin(strike+turn);
                double at=-len/2;
                while(at<len/2&&made<wanted) {
                    double size=Math.pow(rng.nextDouble(),1.6);
                    double h=(20+70*size)*Math.sqrt(scale)*(.7+.3*activity);
                    double radius=h/(.30+.08*rng.nextDouble());
                    double jitter=(rng.nextDouble()*2-1)*radius*.35;
                    double x=cx+along0*sc-across0*ss+at*rc-jitter*rs,z=cz+along0*ss+across0*sc+at*rs+jitter*rc;
                    at+=radius*(2.0+1.4*rng.nextDouble());
                    boolean clear=true;
                    for(var o:local) if(Math.hypot(o[0]-x,o[1]-z)<(o[2]+radius)*.82) {clear=false;break;}
                    if(!clear||crowded(x,z,radius,.9,true)) continue;
                    local.add(new double[]{x,z,radius});
                    rng.nextLong();                        // the cone's seed
                    rng.nextDouble();                      // breached or not
                    rng.nextBoolean();rng.nextDouble();    // the breach's bearing
                    rng.nextDouble();                      // youth
                    for(int d=0;d<4;d++) rng.nextDouble(); // profile, rotation, crater radius, crater depth
                    made++;
                }
            }
            // Fissure rows: spatter cones strung along one fissure, overlapping into a rampart with a row of vents in it.
            int fissures=rng.nextDouble()<.4+.4*activity?1+(rng.nextDouble()<.3?1:0):0;
            for(int f=0;f<fissures;f++) {
                double along0=(rng.nextDouble()*2-1)*length*.4,across0=(rng.nextDouble()*2-1)*width*.5;
                double turn=(rng.nextDouble()-.5)*.25,len=length*(.4+.5*rng.nextDouble());
                double curve=(rng.nextDouble()-.5)*.6/len;
                double at=-len/2,heading=strike+turn;
                double x=cx+along0*Math.cos(strike)-across0*Math.sin(strike)-Math.cos(heading)*len/2;
                double z=cz+along0*Math.sin(strike)+across0*Math.cos(strike)-Math.sin(heading)*len/2;
                while(at<len/2) {
                    // The rampart stands SPATTER_RISE taller than its footing says (a steep, welded pile of spatter near its angle of repose, 28 to 34 degrees),
                    // on the footing it always had, so the vents keep their places. The scattered cones that used to rise round the
                    // rows (VO-13 removed them) gave the rift caves the volcanic pile they need under a row; the rampart carries it itself.
                    double h0=(6+10*rng.nextDouble())*Math.sqrt(scale),radius=h0/(.26+.08*rng.nextDouble()),h=h0*SPATTER_RISE;
                    double step=radius*(.9+.5*rng.nextDouble());
                    x+=Math.cos(heading)*step;z+=Math.sin(heading)*step;heading+=curve*step;at+=step;
                    if(crowded(x,z,radius,.9,true)) continue;
                    add(new Edifice(-1,Kind.CINDER,Setting.RIFT,face,x,z,radius,h,0,1,.7+.3*rng.nextDouble(),heading,
                            radius*(.42+.1*rng.nextDouble()),h*.5,OPEN,0,.05,.9,.05,false,group,-2-f,from,rng.nextLong()));
                }
            }
        }

        // ---- VO-15: lava domes, maars and monogenetic fields ----
        /** A stream of its own for the type draws, so nothing the earlier siting drew moves. */
        static final long TYPE_SALT=0x7E5D0C15D0AEL;
        /** Placed by {@link #types}: flank domes, domes beside a silicic arc volcano, domes in a field, maars, monogenetic cones,
         *  and the last-resort dome or maar a planet that drew none is given. */
        final int[] typeStats=new int[7];
        /** Whether a form of this radius at (x, z) keeps clear of every placed cone, dome and maar (not of the majors it may stand on,
         *  nor of a lava field, which is the plain they stand on): the minors keep {@code gap} times the sum of the radii apart. */
        boolean clearOfMinors(double x,double z,double radius,double gap) {
            for(var o:placed) {
                if(o.major()||o.kind()==Kind.FIELD) continue;
                if(Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*(o.kind()==Kind.MAAR?Math.max(gap,1):gap)) return false;
            }
            return true;
        }
        /** Dry enough, on its face and with room under the terrain ceiling: the site a dome, maar or cone needs. {@code extra} is the
         *  height of the ground it stands on over the coarse ground (a flank), {@code rise} what it adds. */
        boolean standable(int face,double x,double z,double radius,double extra,double rise,boolean flank) {
            int cell=grid.cellAt(x,z);
            if(grid.face(cell)!=face||!inside(face,x,z,radius*1.3)) return false;
            if(height[cell]+extra<sea+(flank?8:6)) return false;
            return PlanetModel.MAX_TERRAIN_Y-HEADROOM-highest(face,x,z,radius*.4)-extra>=rise;
        }
        Edifice newDome(Setting setting,int face,double x,double z,double base,double silica,double youth,double erosion,int group,int order,
                        double from,long ds,double bearing) {
            var cls=SizeClass.of(ds);double u=Noise.unit(ds^0x5A1L);
            double radius=cls.radius(DOME_RADIUS,u),h=cls.radius(DOME_HEIGHT,Noise.clamp(u+.25*(Noise.unit(ds^0x5A2L)-.5),0,1));
            return new Edifice(-1,Kind.DOME,setting,face,x,z,radius,h,base,1,.8+.2*Noise.unit(ds^3),bearing,0,0,NONE,0,silica,youth,erosion,
                    false,group,order,from,ds);
        }
        Edifice newMaar(Setting setting,int face,double x,double z,double base,double wet,double youth,int group,int order,double from,long ms) {
            var cls=SizeClass.of(ms);double u=Noise.unit(ms^0x5A1L);
            double crater=cls.radius(MAAR_CRATER,u),ring=cls.radius(MAAR_RING,Noise.unit(ms^0x5A2L));
            double depth=cls.radius(MAAR_DEPTH,Noise.clamp(u+.3*(Noise.unit(ms^0x5A3L)-.5),0,1));
            double radius=crater*(2.05+.3*Noise.unit(ms^0x5A4L));
            return new Edifice(-1,Kind.MAAR,setting,face,x,z,radius,ring,base,1,.9+.1*Noise.unit(ms^3),2*Math.PI*Noise.unit(ms^4),crater,depth,OPEN,0,
                    .1+.15*Noise.unit(ms^5),youth,Noise.clamp((1-youth)*.5,0,1),wet>MAAR_WET,group,order,from,ms);
        }
        Edifice newCone(Setting setting,int face,double x,double z,double base,double silica,double youth,double erosion,int group,int order,
                        double from,long cs,double heading) {
            var rng=new SplittableRandom(cs);
            double radius=SizeClass.of(cs).radius(CONE_RADIUS,rng.nextDouble()),h=radius*(.36+.06*rng.nextDouble());
            boolean breached=rng.nextDouble()<.4;
            return new Edifice(-1,Kind.CINDER,setting,face,x,z,radius,h,base,1,.8+.2*rng.nextDouble(),heading,radius*(.32+.1*rng.nextDouble()),
                    h*(.3+.2*rng.nextDouble()),breached?BREACHED:OPEN,heading+(rng.nextDouble()-.5)*.6,silica,youth,erosion,false,group,order,from,cs);
        }
        double wetAt(int face,double x,double z) {
            var fp=grid.facePoint(x,z);
            return wet(face,fp.u(),fp.v(),continental[grid.cellAt(x,z)]);
        }
        void types() {
            int majors=placed.size();
            // 1. Lava domes of the silicic arc volcanoes: a flank dome or two high on the cone (Chaos Crags), and a cluster of domes
            //    out beyond its foot, alone on the arc (Lassen). More of both the younger the volcano.
            for(int i=0;i<majors;i++) {
                var p=placed.get(i);
                if(!p.major()||!silicic(p)) continue;
                var rng=new SplittableRandom(p.seed()^TYPE_SALT);
                double silica=Math.min(1,p.silica()*1.08+.08);
                int flank=(int)Math.floor(rng.nextDouble()*3.2*(.45+.55*p.youth()));
                for(int k=0;k<flank;k++) {
                    long ds=rng.nextLong();
                    double t=Math.max(.5,(p.crater()+1.2*DOME_RADIUS[0][0])/p.radius())+.3*rng.nextDouble(),b=rng.nextDouble()*2*Math.PI;
                    if(t>.88) continue;
                    double x=p.x()+Math.cos(b)*t*p.radius(),z=p.z()+Math.sin(b)*t*p.radius();
                    double flankH=p.height()*Math.pow(1-t,p.profile());
                    var d=newDome(Setting.FLANK,p.face(),x,z,p.base(),Math.min(1,silica+.1*rng.nextDouble()),p.youth(),p.erosion()*.5,p.group(),i,p.fromBoundary(),ds,b);
                    if(!standable(p.face(),x,z,d.radius(),flankH,d.height(),true)||!clearOfMinors(x,z,d.radius(),.9)) continue;
                    add(d);typeStats[0]++;
                }
                // The cluster: one to four domes round a point clear of the foot.
                if(rng.nextDouble()<.45+.45*p.youth()) {
                    double b=rng.nextDouble()*2*Math.PI,spread=.9;
                    int want=1+rng.nextInt(4);
                    for(int tries=0,made=0;tries<want*5&&made<want;tries++) {
                        long ds=rng.nextLong();
                        double ring=p.radius()*(1.02+.55*rng.nextDouble())+60,a=b+(rng.nextDouble()-.5)*spread;
                        double x=p.x()+Math.cos(a)*ring,z=p.z()+Math.sin(a)*ring;
                        var d=newDome(p.setting(),p.face(),x,z,height[grid.cellAt(x,z)],Math.min(1,silica+.1*rng.nextDouble()),p.youth()*.9,p.erosion(),
                                p.group(),0,p.fromBoundary(),ds,rng.nextDouble()*2*Math.PI);
                        if(!standable(p.face(),x,z,d.radius(),0,d.height(),false)||crowded(x,z,d.radius(),.85,true)||!clearOfMinors(x,z,d.radius(),.9)) continue;
                        add(d);typeStats[1]++;made++;
                    }
                }
            }
            // 2. Monogenetic fields: on every rift's lava plain (replacing the scattered scoria cones VO-13 removed), and behind the
            //    front of the continental arcs.
            for(var f:riftFields)
                monogenetic(Setting.RIFT,f.face(),f.x(),f.z(),f.length(),f.width(),f.strike(),.05,.6+.4*f.activity(),f.group(),f.from(),f.seed(),
                        f.index()==0?.5:.12,true);
            for(int i=0;i<majors;i++) {
                var p=placed.get(i);
                if(p.kind()!=Kind.STRATO||p.setting()!=Setting.ARC) continue;
                var rng=new SplittableRandom(p.seed()^TYPE_SALT^0xBAC4L);
                if(rng.nextDouble()>=.35+.4*p.youth()) continue;
                double back=p.breachBearing()+Math.PI+(rng.nextDouble()-.5)*.8,at=p.radius()*(1.5+.8*rng.nextDouble())+80;
                double length=260+240*rng.nextDouble();
                monogenetic(Setting.ARC,p.face(),p.x()+Math.cos(back)*at,p.z()+Math.sin(back)*at,length,length*.34,p.bearing(),.1+.1*p.silica(),
                        p.youth()*.9,p.group(),p.fromBoundary(),rng.nextLong(),.1,false);
            }
            // 3. A planet that drew none of a type is given one (the card's bar: every preset holds a dome and a maar), beside the most
            //    silicic major or in a rift field's plain.
            boolean dome=false,maar=false;
            for(var e:placed) {dome|=e.kind()==Kind.DOME;maar|=e.kind()==Kind.MAAR;}
            if(!dome) lastResort(Kind.DOME);
            if(!maar) lastResort(Kind.MAAR);
        }
        /** One monogenetic field: 4 to 15 small dark cinder cones, maars and (a few) small domes in en-echelon rows along {@code strike},
         *  never red. The first feature asked is a maar, so a field holds one wherever it can. {@code domeShare} of the rest are domes
         *  (rhyolite ones at a rift's evolved centres). */
        void monogenetic(Setting setting,int face,double cx,double cz,double length,double width,double strike,double silica,double youth,int group,
                         double from,long fs,double domeShare,boolean evolved) {
            var rng=new SplittableRandom(fs^TYPE_SALT);
            int wanted=4+rng.nextInt(12),rows=1+rng.nextInt(3),made=0,asked=0;
            double sc=Math.cos(strike),ss=Math.sin(strike);
            for(int row=0;row<rows&&made<wanted;row++) {
                double along0=(rng.nextDouble()*2-1)*length*.45,across0=(rng.nextDouble()*2-1)*width*.7;
                double turn=(rng.nextDouble()-.5)*.5,len=length*(.55+.45*rng.nextDouble());
                double rc=Math.cos(strike+turn),rs=Math.sin(strike+turn),at=-len/2;
                int perRow=Math.max(2,(wanted-made+rows-row-1)/(rows-row));
                for(int k=0;k<perRow&&at<len/2&&made<wanted;k++) {
                    long ms=rng.nextLong();double roll=rng.nextDouble();
                    boolean maar=asked==0||roll<.28,dome=!maar&&roll>1-domeShare;
                    asked++;
                    double radius=maar?newMaar(setting,face,0,0,0,0,youth,group,-1,from,ms).radius()
                            :dome?newDome(setting,face,0,0,0,0,0,0,group,-1,from,ms,0).radius():newCone(setting,face,0,0,0,silica,youth,.05,group,-1,from,ms,0).radius();
                    // The en-echelon stagger: each feature steps off the row's line, alternating, by about its own radius.
                    double jitter=((k&1)==0?1:-1)*radius*(.3+.3*rng.nextDouble());
                    double x=cx+along0*sc-across0*ss+(at+radius)*rc-jitter*rs,z=cz+along0*ss+across0*sc+(at+radius)*rs+jitter*rc;
                    at+=2*radius+radius*(.3+.5*rng.nextDouble());
                    int cell=grid.cellAt(x,z);
                    double base=height[cell];
                    Edifice e;
                    if(maar) {
                        if(relief(face,x,z,radius*.8)>30) continue;
                        e=newMaar(setting,face,x,z,base,wetAt(face,x,z),youth,group,-1,from,ms);
                    } else if(dome) {
                        e=newDome(setting,face,x,z,base,evolved?.55+.4*Noise.unit(ms^0x51L):Math.min(.5,.2+.3*Noise.unit(ms^0x51L)),youth,.1,group,-1,from,ms,
                                rng.nextDouble()*2*Math.PI);
                    } else e=newCone(setting,face,x,z,base,silica,youth,.05,group,-1,from,ms,strike+turn+(rng.nextDouble()-.5)*.5);
                    if(!standable(face,x,z,e.radius(),0,e.height(),false)||crowded(x,z,e.radius(),.9,true)||!clearOfMinors(x,z,e.radius(),e.kind()==Kind.MAAR?1:.85)) continue;
                    add(e);made++;
                    typeStats[maar?3:dome?2:4]++;
                }
            }
        }
        /** The dome or maar a planet that drew none is given: the nearest clear ground to a parent, tried round a few rings and bearings
         *  (a dome by the most silicic major, a maar by a rift's plain). */
        void lastResort(Kind kind) {
            var parents=new ArrayList<Edifice>();
            for(var e:placed) if(e.major()||e.kind()==Kind.FIELD) parents.add(e);
            if(kind==Kind.DOME) parents.sort(Comparator.comparingDouble((Edifice e)->-(silicic(e)?1+e.silica():e.major()?.5:0)).thenComparingInt(Edifice::id));
            else parents.sort(Comparator.comparingDouble((Edifice e)->e.kind()==Kind.FIELD?0:1).thenComparingInt(Edifice::id));
            for(var p:parents) {
                var rng=new SplittableRandom(Noise.mix(p.seed()^TYPE_SALT^0x1A57L^kind.ordinal()));
                Setting setting=p.setting()==Setting.HOTSPOT?Setting.RIFT:p.setting();
                for(int ring=0;ring<3;ring++) for(int a=0;a<12;a++) {
                    double ang=2*Math.PI*(a+rng.nextDouble())/12,d=p.radius()*(1.05+.35*ring)+(p.kind()==Kind.FIELD?60:90);
                    double x=p.x()+Math.cos(ang)*d,z=p.z()+Math.sin(ang)*d;
                    int cell=grid.cellAt(x,z),face=grid.face(cell);
                    long ds=rng.nextLong();
                    Edifice e=kind==Kind.DOME?newDome(setting,face,x,z,height[cell],Math.min(1,Math.max(.3,p.silica())+.1),p.youth()*.9,.1,p.group(),-1,p.fromBoundary(),ds,ang)
                            :newMaar(setting,face,x,z,height[cell],wetAt(face,x,z),p.youth()*.9,p.group(),-1,p.fromBoundary(),ds);
                    if(!standable(face,x,z,e.radius(),0,e.height(),false)||crowded(x,z,e.radius(),.85,true)||!clearOfMinors(x,z,e.radius(),kind==Kind.MAAR?1:.9)
                            ||relief(face,x,z,e.radius()*.8)>30) continue;
                    add(e);typeStats[5]++;return;
                }
            }
        }
        // ---- flank cones ----
        void flankCones() {
            int majors=placed.size();
            for(int i=0;i<majors;i++) {
                var e=placed.get(i);
                if(e.kind()!=Kind.STRATO&&e.kind()!=Kind.SHIELD) continue;
                var rng=new SplittableRandom(e.seed()^0xF1A4L);
                int n=(int)Math.floor(rng.nextDouble()*(e.kind()==Kind.SHIELD?4:2.6)*(.3+.7*e.youth()));
                // A radial fissure the flank cones rise along.
                double bearing=rng.nextDouble()*2*Math.PI;
                for(int k=0;k<n;k++) {
                    // VO-14 size A: a cone is small, medium or big by its own seed, 30 to 88 blocks across its foot.
                    long coneSeed=rng.nextLong();
                    double radius=SizeClass.of(coneSeed).radius(CONE_RADIUS,rng.nextDouble()),h=radius*(.36+.06*rng.nextDouble());
                    // Clear of the crater or caldera: a cone on its rim would fall in.
                    double t=Math.max(.38,(e.crater()+1.4*radius)/e.radius())+.4*rng.nextDouble(),b=bearing+(rng.nextDouble()-.5)*.5;
                    if(t>.85) continue;
                    double x=e.x()+Math.cos(b)*t*e.radius(),z=e.z()+Math.sin(b)*t*e.radius();
                    // Only where the flank stands out of the sea: a cone on a drowned flank is a seamount nobody sees, and a
                    // ring on the sea bed in the plan.
                    double flank=e.height()*(e.kind()==Kind.SHIELD?Math.pow(1-Math.pow(t,1.5+.8*e.elongation()),e.profile()):Math.pow(1-t,e.profile()));
                    if(height[grid.cellAt(x,z)]+flank<sea+8) continue;
                    boolean clear=true;
                    for(int j=majors;j<placed.size();j++) {var o=placed.get(j);if(Math.hypot(o.x()-x,o.z()-z)<(o.radius()+radius)*.9) clear=false;}
                    if(!clear) continue;
                    boolean breached=rng.nextDouble()<.45;
                    add(new Edifice(-1,Kind.CINDER,Setting.FLANK,e.face(),x,z,radius,h,e.base(),1,.8+.2*rng.nextDouble(),b,
                            radius*(.32+.1*rng.nextDouble()),h*(.3+.2*rng.nextDouble()),breached?BREACHED:OPEN,b+(rng.nextDouble()-.5)*.6,
                            e.silica()*.6,e.youth(),e.erosion()*.5,false,e.group(),i,e.fromBoundary(),coneSeed));
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------
    // Persistence: the records, written after the wonders. Bounded decoding, as every other field in the snapshot is.

    void write(DataOutput out) throws IOException {
        out.writeInt(edifices.size());
        for(var e:edifices) {
            out.writeByte(e.kind().ordinal());out.writeByte(e.setting().ordinal());out.writeByte(e.face());
            for(double d:new double[]{e.x(),e.z(),e.radius(),e.height(),e.base(),e.profile(),e.elongation(),e.bearing(),e.crater(),
                    e.craterDepth(),e.breachBearing(),e.silica(),e.youth(),e.erosion(),e.fromBoundary()}) out.writeDouble(d);
            out.writeByte(e.summit());out.writeBoolean(e.lake());out.writeInt(e.group());out.writeInt(e.order());out.writeLong(e.seed());
        }
        out.writeUTF(census);
    }
    static Volcanoes read(DataInput in,PlanetGrid grid,long seed) throws IOException {
        int n=in.readInt();
        if(n<0||n>200_000) throw new IOException("Invalid stored volcano count "+n);
        var list=new ArrayList<Edifice>(n);
        var kinds=Kind.values();var settings=Setting.values();
        for(int i=0;i<n;i++) {
            int kind=in.readByte(),setting=in.readByte(),face=in.readByte();
            if(kind<0||kind>=kinds.length||setting<0||setting>=settings.length||face<0||face>=grid.config.faces())
                throw new IOException("Invalid stored volcano at "+i);
            double[] d=new double[15];
            for(int k=0;k<d.length;k++) {d[k]=in.readDouble();if(!Double.isFinite(d[k])) throw new IOException("Invalid stored volcano geometry at "+i);}
            int summit=in.readByte();boolean lake=in.readBoolean();int group=in.readInt(),order=in.readInt();long s=in.readLong();
            if(summit<0||summit>NONE||!(d[2]>0)||!(d[3]>0)||!(d[6]>0)||d[6]>1||d[8]<0||d[9]<0) throw new IOException("Invalid stored volcano form at "+i);
            list.add(new Edifice(i,kinds[kind],settings[setting],face,d[0],d[1],d[2],d[3],d[4],d[5],d[6],d[7],d[8],d[9],summit,d[10],
                    d[11],d[12],d[13],lake,group,order,d[14],s));
        }
        String census=in.readUTF();
        return new Volcanoes(grid,seed,list,census);
    }
}
