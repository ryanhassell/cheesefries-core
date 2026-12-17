package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** R203 and R229. Tufa towers: limestone precipitated where calcium-bearing spring water rises into a carbonate lake,
 *  then left standing as the lake shrinks. So a tower is sited by three facts, each already a field in the model:
 *  the arid closed basin that makes the lake alkaline ({@link SubBiomes#sodaLake}); a spring, which needs water
 *  arriving underground from somewhere else ({@link Geology#groundwater}); and the lake, because a tower grows under
 *  its water — at any depth a spring rises through — and is left on the shore the water has left
 *  ({@link SodaShore}).
 *
 *  A tower's height is measured from the bed it grew on, not from the water: in the shallows most break the surface,
 *  in the basin the tall ones stand out of the lake as spire islands and the rest are reefs a diver finds. On the
 *  sandy stretches of that shore the springs rose through sand instead of water, and what they left is sand tufa:
 *  low, knobbly columns of cemented sand, paler and shorter than the lake's towers, which the wind has dug out.
 *
 *  The layout is a cluster process, and that is the R168 question rather than a detail. A grove of tufa is a
 *  spring line: one fracture feeding a dozen vents a few metres apart, then open shore to the next. A field on a
 *  spacing reads as planted. So grove sites are scattered uniformly over parent cells with a random count each,
 *  thinned by the spring strength where they fall, and every grove throws a random number of spires with
 *  Gaussian offsets at its own spread. Spires then keep only the ones whose centre stands in the lake or on its
 *  shore, which is what bends a grove along the shoreline instead of leaving it a disc.
 *
 *  Every decision is a pure function of the spire's own centre, never of the column being built, so a tower cut
 *  by a chunk border is built identically from both sides. Pure Java: the generator's decoration, the census
 *  test and the offline render all read this class. */
public final class TufaTowers {
    /** One spire. {@code base} is the model ground under its centre; {@code top} the highest block it reaches;
     *  {@code level} the surface of the lake it belongs to. {@code submerged} spires stand in the lake and the
     *  rest on its shore; {@code sand} spires are sand tufa. */
    public record Spire(double x,double z,int base,int top,double radius,long seed,boolean submerged,double level,boolean sand) {
        public int height() {return top-base;}
        /** A spire in the lake whose crown stands out of the water: a spire island. One that does not is a reef. */
        public boolean breaches() {return submerged&&top>level;}
    }
    /** The shallows, for the census and the render: water up to this deep. Towers are no longer confined to it. */
    public static final double SHALLOW=5;
    /** Highest ground above today's water a tower is left standing on: the band the lake has retreated from.
     *  Mono Lake fell about 14 m after 1941 and its famous groves stand in the lower half of that. */
    public static final double EXPOSED=10;
    /** Furthest a dry grove site or spire may be from the lake's water, in blocks: the widest shore band. */
    public static final double SHORE=SodaShore.WIDTH_MAX*SodaShore.RAGGED;
    /** Grove sites are drawn per parent cell of this many blocks, up to {@link #GROVES} each. */
    static final int PARENT=48,GROVES=4;
    /** Chance a grove site on the strongest spring ground is kept. See {@link #spring}. */
    static final double GROVE_RATE=1;
    static final double MAX_SPREAD=7,MAX_RADIUS=3.6;
    /** The tallest a tower grows from its bed. A tower of this height stands in the basin and needs a broad foot. */
    public static final double MAX_HEIGHT=30;
    /** How much taller than its girth alone allows the rare tall tower is: the spire islands. */
    static final double TALL=1.3;
    /** Grove survival falls off over this many blocks of water past the shallows, to no less than DEEP_FLOOR; and no
     *  grove or spire stands under more than DEEP_MAX of water. With the springs widened, groves reached the floor of
     *  MEDIUM's deepest basin, 47 blocks down: towers no one would ever see, which the old thinning had only ever let
     *  through by chance. */
    static final double DEEP_THIN=30,DEEP_FLOOR=.35,DEEP_MAX=30;
    /** Sand tufa's girth and height bounds, in blocks. */
    static final double SAND_RADIUS=1.8,SAND_LOW=3,SAND_HIGH=6.5;
    /** The most {@link #solid} can widen a spire past its radius: knobs along it, lobes around it, the flared foot.
     *  Lake tufa's bound; sand tufa's lower swell and smaller foot stay inside it. */
    static final double SWELL=1.45*1.35*1.6;
    /** Lean in blocks per block of height, and the wander of the axis about that lean. */
    static final double LEAN=.12,WANDER=.3;
    /** The thinnest a spire gets, crown included. See {@link #solid} for why it is this and not smaller. */
    static final double CORE=1.1;
    /** The most a one-sided knob adds to the radius, in blocks: lake tufa and the knobbier sand tufa. */
    static final double KNOB=.7,SAND_KNOB=1.0;
    /** Furthest a solid block can be from its grove site: three standard deviations of offset, the widest radius at
     *  full swell, and the axis at full lean and wander. A parent cell further than this cannot touch a rectangle. */
    static final int REACH=(int)Math.ceil(3*MAX_SPREAD+MAX_RADIUS*SWELL+SAND_KNOB+LEAN*MAX_HEIGHT+WANDER+1);
    private static final long SALT=0x70FA7043E5L;
    private final PlanetModel model;
    public TufaTowers(PlanetModel model) {this.model=model;}

    /** Every spire whose blocks can fall inside the block rectangle, inclusive. */
    public List<Spire> near(int minX,int minZ,int maxX,int maxZ) {
        var found=new ArrayList<Spire>();
        if(!basinNear((minX+maxX)/2.,(minZ+maxZ)/2.,Math.max(maxX-minX,maxZ-minZ)+2*REACH)) return found;
        for(int pz=Math.floorDiv(minZ-REACH,PARENT);pz<=Math.floorDiv(maxZ+REACH,PARENT);pz++)
            for(int px=Math.floorDiv(minX-REACH,PARENT);px<=Math.floorDiv(maxX+REACH,PARENT);px++)
                groves(px,pz,minX,minZ,maxX,maxZ,found);
        for(var site:springLines())
            if(site.x()>=minX-REACH&&site.x()<=maxX+REACH&&site.z()>=minZ-REACH&&site.z()<=maxZ+REACH)
                for(var spire:grove(site.hash(),site.x(),site.z(),minX,minZ,maxX,maxZ,true).spires())
                    if(spire!=null&&spire.height()>=SHORT) found.add(spire);
        return found;
    }

    /** A grove every soda lake is given whatever the parent cells drew: a spring line on its own water or shore. */
    record SpringLine(int lake,double x,double z,long hash) {}
    /** Groves each soda lake is given of its own, at least and at most, and per coarse cell of its water. A small lake's
     *  water may catch no parent-cell grove site at all -- the census found two of SMALL's five soda lakes, each a single
     *  coarse cell of water, with none even after the spring floors -- and a closed carbonate lake with no tufa in it is
     *  the "empty lake" reported from play. */
    static final int LINES_MIN=2,LINES_MAX=6;
    static final double LINES_PER_CELL=.5;
    /** The least distance between two of one lake's own spring lines, in blocks. */
    static final double LINE_GAP=28;
    private static final Map<PlanetModel,List<SpringLine>> LINES=Collections.synchronizedMap(new WeakHashMap<>());
    /** Every soda lake's own spring lines, found once per planet. For each lake its cells are walked in an order drawn
     *  from the lake, and each cell's ground on a jittered eight-block lattice (itself in a drawn order, so no line sits
     *  on the lattice): a point is kept where it stands in the lake's own SHALLOWS, far enough from the lake's lines
     *  already kept -- in the water because a tower grows from its bed there and always stands, where one on a high shore
     *  can come out too short to be a tower; in the shallows because groundwater reaches a closed lake through its
     *  margins, and a line in the deep basin is a grove of reefs nobody sees. Where the lake has too few shallows for all
     *  its lines, deeper water, and then its shore band. Pure, so every chunk sees the same list. */
    List<SpringLine> springLines() {
        var held=LINES.get(model);
        if(held!=null) return held;
        var soda=SodaLakes.of(model);var grid=model.grid;double cw=model.config.cellWidth();
        var cells=new java.util.TreeMap<Integer,List<Integer>>();
        if(soda.count()>0) for(int i=0;i<grid.count;i++) {
            int id=model.lakes.lake(i);
            if(soda.soda(id)) cells.computeIfAbsent(id,k->new ArrayList<>()).add(i);
        }
        var lines=new ArrayList<SpringLine>();
        int span=(int)Math.ceil(cw*.75/8);
        for(var entry:cells.entrySet()) {
            int lake=entry.getKey();var own=new ArrayList<>(entry.getValue());
            int want=(int)Math.clamp(Math.round(own.size()*LINES_PER_CELL),LINES_MIN,LINES_MAX);
            long base=model.seed^SALT^0x5B1L^lake*0x9E3779B97F4A7C15L;
            Collections.shuffle(own,new java.util.Random(base));
            var kept=new ArrayList<SpringLine>();var deep=new ArrayList<SpringLine>();var shore=new ArrayList<SpringLine>();
            for(int cell:own) {
                if(kept.size()>=want) break;
                double[] b=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
                var offsets=new ArrayList<int[]>();
                for(int j=-span;j<=span;j++) for(int i=-span;i<=span;i++) offsets.add(new int[]{i,j});
                Collections.shuffle(offsets,new java.util.Random(base^cell*0x632BE59BD9B4E019L));
                for(int[] o:offsets) {
                    if(kept.size()>=want) break;
                    long h=Noise.mix(base^cell*0xC2B2AE3D27D4EB4FL^(o[0]*977L+o[1])*0xD6E8FEB86659FD93L);
                    double x=b[0]+8*(o[0]+Noise.unit(h^0x11L)-.5),z=b[1]+8*(o[1]+Noise.unit(h^0x12L)-.5);
                    var s=model.column((int)Math.floor(x),(int)Math.floor(z));
                    boolean wet=soda.water(s,x,z)&&soda.lake(s,x,z)==lake;
                    if(!wet&&(shore.size()>=want||anchor(x,z)==null)) continue;
                    if(wet&&s.water()-s.height()>SHALLOW&&deep.size()>=want) continue;
                    var line=new SpringLine(lake,x,z,h);
                    var into=!wet?shore:s.water()-s.height()>SHALLOW?deep:kept;
                    boolean crowded=false;
                    for(var k:into) if(Math.hypot(k.x()-x,k.z()-z)<LINE_GAP) {crowded=true;break;}
                    if(!crowded) into.add(line);
                }
            }
            for(var line:deep) {if(kept.size()>=want) break;kept.add(line);}
            for(var line:shore) {if(kept.size()>=want) break;kept.add(line);}
            lines.addAll(kept);
        }
        var built=List.copyOf(lines);
        LINES.putIfAbsent(model,built);
        return LINES.get(model);
    }
    /** Could a soda lake be close enough to matter? A cheap coarse gate so that nearly every chunk on a planet, none
     *  of which is near one, pays a few dozen array reads and no column samples. Lake water stands within 1.15
     *  cells of its lake's cell, and no block of a tower is more than {@link #REACH} plus {@link #SHORE} blocks from
     *  the water that anchors it, so two cells beyond the rectangle's own reach is a complete search. */
    private boolean basinNear(double x,double z,int span) {
        return SodaLakes.of(model).near(x,z,2+(int)Math.ceil((span/2.+SHORE)/model.config.cellWidth()));
    }
    private void groves(int px,int pz,int minX,int minZ,int maxX,int maxZ,List<Spire> found) {
        for(int g=0;g<GROVES;g++) {
            long h=Noise.mix(model.seed^SALT^px*0x9E3779B97F4A7C15L^pz*0x632BE59BD9B4E019L^g*0x85157AF5D66D8415L);
            double gx=(px+Noise.unit(h))*PARENT,gz=(pz+Noise.unit(h^0x51ED27L))*PARENT;
            if(gx<minX-REACH||gx>maxX+REACH||gz<minZ-REACH||gz>maxZ+REACH) continue;
            for(var spire:grove(h,gx,gz,minX,minZ,maxX,maxZ,false).spires())
                if(spire!=null&&spire.height()>=SHORT) found.add(spire);
        }
    }
    /** One grove site: the clause that refused it, or its spires that can reach the rectangle, each null where its ground
     *  refused it (and possibly shorter than a tower, which {@link #groves} drops and the census counts). A lake's own
     *  spring line ({@code own}) is not thinned: it is there because the lake has to have one. */
    private Grove grove(long h,double gx,double gz,int minX,int minZ,int maxX,int maxZ,boolean own) {
        var drawn=new ArrayList<Spire>();
        {
            // Thinning, not placement: a site survives in proportion to the spring there, so a grove never appears
            // on ground without water coming up through it, and dense stretches of shore alternate with bare ones.
            double keep=Noise.unit(h^0x7A11L),rate=GROVE_RATE*spring(gx,gz);
            if(!own&&keep>=rate) return new Grove(1,drawn);
            var site=anchor(gx,gz);
            if(site==null) return new Grove(2,drawn);
            if(site[2]>DEEP_MAX) return new Grove(3,drawn);
            // Fewer in the deep basin: groundwater reaches a closed lake through its margins, and a render of the basin
            // thinned only by the spring field strewed reefs across the whole floor as evenly as the shallows.
            if(!own&&keep>=rate*Noise.clamp(1-(site[2]-SHALLOW)/DEEP_THIN,DEEP_FLOOR,1)) return new Grove(3,drawn);
            double level=site[0];boolean sand=site[1]>0;
            // Skewed toward small groves: most spring lines feed a handful of vents and a few feed many.
            // A sand tufa grove is a few columns standing apart: the wind dug the sand from between them, and a render
            // of lake-sized groves in sand showed one lumpy mound where the columns should be.
            double size=Noise.unit(h^0x3C0FL);int spires=sand?2+(int)(size*size*7):4+(int)(size*size*18);
            double spread=sand?3+(MAX_SPREAD-3)*Noise.unit(h^0x5E7DL):1.8+(MAX_SPREAD-1.8)*Noise.unit(h^0x5E7DL);
            // The water stand the grove grew under, above today's surface. Shared by the grove, which is what
            // makes one grove's crowns roughly agree and the next grove's sit a different height.
            double stand=3+7*Noise.unit(h^0x2B9L);
            for(int i=0;i<spires;i++) {
                long k=Noise.mix(h^(i+1)*0xD6E8FEB86659FD93L);
                double r1=Math.sqrt(-2*Math.log(1-Noise.unit(k))),angle=2*Math.PI*Noise.unit(k^0x1F);
                double x=gx+spread*Noise.clamp(r1,0,3)*Math.cos(angle),z=gz+spread*Noise.clamp(r1,0,3)*Math.sin(angle);
                if(x+REACH<minX||x-REACH>maxX||z+REACH<minZ||z-REACH>maxZ) continue;
                drawn.add(sand?sandSpire(x,z,level,k):spire(x,z,level,stand+3*(Noise.unit(k^0x3F)+Noise.unit(k^0x4F)-1),k));
            }
        }
        return new Grove(0,drawn);
    }
    /** How strongly water comes up through the ground here, 0 to 1. The groundwater field is coarse, so it decides
     *  which stretches of a basin have more springs; the fracture term decides where along that stretch they break out,
     *  at a grove-to-grove scale of a couple of hundred blocks. Measured mean groundwater over soda-lake columns was .06
     *  to .23 across the six presets, so the field is scaled to saturate at .25.
     *
     *  Every soda lake has springs, and the floors below say so. A closed basin holds water at all only because water
     *  arrives, and a carbonate lake's own chemistry is spring water rising into it; the first version let both terms
     *  reach zero, and the census found the spring thinning refusing 181 of 211 grove sites round SMALL's two empty
     *  lakes and 17,208 of 21,868 round MEDIUM's -- two of SMALL's five soda lakes stood with no tower at all, which is
     *  the "empty lakes" reported from play. So groundwater only ever lifts the chance, from {@link #SPRING_FLOOR}, and a
     *  stretch between fractures keeps {@link #FRACTURE_FLOOR} of it: groves still crowd the fracture lines and thin
     *  between them, but no lake is without them. */
    double spring(double x,double z) {
        var p=model.grid.facePoint(x,z);
        double water=Noise.clamp(SPRING_FLOOR+model.grid.interpolate(model.geology.groundwaterField(),p.face(),p.u(),p.v())/.25,0,1);
        double fracture=FRACTURE_FLOOR+(1-FRACTURE_FLOOR)*Noise.smooth(Noise.clamp(.5+1.4*Noise.value(model.seed^SALT^0x0F4A7L,x/170,0,z/170),0,1));
        return water*fracture;
    }
    /** The least of the groundwater term, and the share of the spring a stretch between fracture lines keeps. */
    static final double SPRING_FLOOR=.4,FRACTURE_FLOOR=.3;
    /** The lake a grove's springs rise into, as {level, sand, depth}, or null where the site feeds none. A site in the lake
     *  is anchored to its own water at whatever depth. A dry site must be on the lake's shore band, low enough to
     *  have been under the old water: an earlier version looked for water in rings out to 24 blocks, which both
     *  cost two dozen column samples a site and let groves stand where the biome did not reach, so the shore is now
     *  the one the biome takes. A sandy shore's springs leave sand tufa. */
    double[] anchor(double x,double z) {
        var s=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(SubBiomes.sodaLake(model,s,x,z)) return new double[]{s.water(),0,s.water()-s.height()};
        var place=SodaLakes.of(model).shore().at(s,x,z);
        if(place==null||place.above()<0||place.above()>EXPOSED) return null;
        return new double[]{place.level(),place.sandy()?1:0,0};
    }
    /** The lake tufa spire at this centre for a grove anchored to a lake at {@code level}, or null where none
     *  belongs. {@code rise} is how far above today's water the grove's old stand let crowns grow. */
    private Spire spire(double x,double z,double level,double rise,long seed) {
        var s=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(s.channelDistance()<=1.3||s.temperature()<=SubBiomes.SALT_FROST) return null;
        boolean submerged;
        if(SubBiomes.sodaLake(model,s,x,z)) {
            if(s.water()-s.height()>DEEP_MAX) return null;
            level=s.water();submerged=true;
        }
        else {
            var place=SodaLakes.of(model).shore().at(s,x,z);
            if(place==null||place.above()<0||place.above()>EXPOSED) return null;
            submerged=false;
        }
        int base=(int)Math.floor(s.height());
        // Mostly slender, a few massive: a thin spire is one vent, a broad mound is many that grew together.
        double radius=CORE+(MAX_RADIUS-CORE)*Math.pow(Noise.unit(seed^0x2F),2.2);
        // Grown from the bed. No taller than about three and a half widths, because a thin spire run up ten blocks
        // rendered as a fence post; a rare few run past their girth's usual height, and in the basin those are the
        // ones that reach the air.
        double tall=Noise.unit(seed^0x5FL);
        double growth=Math.min(Math.min(MAX_HEIGHT,3+7*radius),(3+4.5*radius)*(1+TALL*tall*tall));
        int top=Math.min(base+(int)growth,(int)Math.floor(level+rise));
        return new Spire(x,z,base,top,radius,seed,submerged,level,false);
    }
    /** A sand tufa column at this centre, or null where it would not stand on the lake's sandy shore. */
    private Spire sandSpire(double x,double z,double level,long seed) {
        var s=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(s.channelDistance()<=1.3||s.temperature()<=SubBiomes.SALT_FROST) return null;
        var place=SodaLakes.of(model).shore().at(s,x,z);
        if(place==null||!place.sandy()||place.above()<0||place.above()>EXPOSED) return null;
        int base=(int)Math.floor(s.height());
        double radius=CORE+(SAND_RADIUS-CORE)*Math.pow(Noise.unit(seed^0x2F),1.6);
        // Low, and lower still where the sand is thin: the columns are as tall as the sand that was dug from round them.
        int top=base+(int)(SAND_LOW+(SAND_HIGH-SAND_LOW)*Noise.unit(seed^0x5FL)*Noise.clamp(radius/SAND_RADIUS+.3,0,1));
        return new Spire(x,z,base,top,radius,seed,false,level,true);
    }

    /** Whether the spire fills the block at (x,y,z).
     *
     *  Knobbly, leaning columns rather than cones, and each property here was put in by a silhouette render of the
     *  first version, which drew two kinds of tower and no others: poles a single block wide and ten tall, and
     *  smooth symmetric pyramids. So the axis leans a little in a direction of its own and wanders about the
     *  lean; the radius tapers only gently, swells and pinches along the height at a wavelength of the spire's
     *  own, and bulges into lobes around it; the foot flares where the first crust spread over the bed; and the
     *  crown is a dome, not a point. Sand tufa leans less, barely flares, and pinches and knobs at a shorter
     *  wavelength with bigger one-sided knobs: the cemented sand around each vent is lumpy, and the wind has taken
     *  the loose sand between the lumps.
     *
     *  Nothing floats, by arithmetic rather than by a repair pass. The axis moves at most LEAN plus the wander's
     *  steepest slope, .12 + .3 x 3.75 / 4.5 = .37 blocks per block of height, and the radius never drops below
     *  {@link #CORE}: the block holding the axis is at most .71 from it, so at most 1.08 from the axis one block
     *  down, inside that layer's radius. Every layer's core stands on the layer below, and every other block of
     *  a slice is joined to its core through the slice, which is star-shaped about the axis. */
    public static boolean solid(Spire s,int x,int y,int z) {
        if(y>s.top||y<s.base-4) return false;
        double dx=x+.5-axisX(s,y),dz=z+.5-axisZ(s,y),d2=dx*dx+dz*dz;
        double knobMax=s.sand?SAND_KNOB:KNOB;
        double reach=Math.max(CORE,s.radius*SWELL)+knobMax;
        if(d2>=reach*reach) return false;
        double above=y+.5-s.base,t=Noise.clamp(above/(s.top+1-s.base),0,1);
        double knob=s.sand?1.1+.8*Noise.unit(s.seed^0x6E0BL):1.8+1.4*Noise.unit(s.seed^0x6E0BL);
        double swell=s.sand?.4:.45,lobe=s.sand?.4:.35,foot=s.sand?.25:.6;
        double r=s.radius*(1-.3*Math.pow(t,1.5))*(1+swell*Noise.value(s.seed,.5,y/knob,.5))*(1+foot*Noise.clamp(1-above/2.5,0,1));
        double d=Math.sqrt(d2),ux=d>1e-6?dx/d:1,uz=d>1e-6?dz/d:0;
        r*=1+lobe*Noise.value(s.seed^0x6B3L,ux*1.1+7,y/(s.sand?2.2:3.6),uz*1.1+7);
        double crown=(s.top+1-(y+.5))/Math.max(1.5,.8*s.radius);
        if(crown<1) r*=Math.sqrt(crown);
        // Knobs ADDED on one side at a time, after the floor: scaling alone left every thin spire clamped at the
        // floor, a straight-sided post, since a factor of anything times a radius near CORE is still under it.
        r=Math.max(r,CORE)+knobMax*Math.max(0,Noise.value(s.seed^0x4B0BL,ux*.9+3,y/(s.sand?1.1:1.7),uz*.9+3));
        return d2<r*r;
    }
    /** Where the spire's axis passes at height y. The lean starts at the base; the wander runs below it too. */
    public static double axisX(Spire s,int y) {return s.x+lean(s,y,Math.cos(2*Math.PI*Noise.unit(s.seed^0x1EA7L)),0x3A1L);}
    public static double axisZ(Spire s,int y) {return s.z+lean(s,y,Math.sin(2*Math.PI*Noise.unit(s.seed^0x1EA7L)),0x3A2L);}
    private static double lean(Spire s,int y,double direction,long salt) {
        double above=y+.5-s.base;
        return (s.sand?.4:1)*LEAN*Noise.unit(s.seed^0x7117L)*direction*Math.max(0,above)+WANDER*Noise.value(s.seed^salt,.5,above/4.5,.5);
    }
    /** R229. Where the spring that built a spire in the lake still comes up through the bed: the block column at the
     *  tower's foot the water rises from, as {x, z}, or null where the spire has no running vent. A tower is the cause
     *  and the bubbles are the effect, so a vent is never placed anywhere else: at the first column out from the
     *  spire's axis, along a bearing of its own, that the spire does not fill for two blocks above its base, so the
     *  stream rises in open water hard against the foot. Only lake tufa in the lake vents — sand tufa is a dry shore's
     *  relic and a shore tower stands where the water has gone — and only where the spring still runs: a spire vents
     *  with the chance {@link #spring} gives the ground under it, so a grove on strong springs bubbles at most of its
     *  towers and one on weak springs at few, and relict towers stand silent. Pure, like everything here, so the
     *  chunk that holds the vent writes it whichever chunk holds the tower. */
    public int[] vent(Spire s) {
        if(!s.submerged()||s.sand()) return null;
        if(Noise.unit(s.seed()^0x7E47L)>=spring(s.x(),s.z())) return null;
        double bearing=2*Math.PI*Noise.unit(s.seed()^0x5E17L),cx=axisX(s,s.base()+1),cz=axisZ(s,s.base()+1),reach=extent(s)+1.5;
        for(double r=.5;r<=reach;r+=.5) {
            int x=(int)Math.floor(cx+r*Math.cos(bearing)),z=(int)Math.floor(cz+r*Math.sin(bearing));
            if(!solid(s,x,s.base()+1,z)&&!solid(s,x,s.base()+2,z)) return new int[]{x,z};
        }
        return null;
    }
    /** R229. Whether a spring breaks through the bare bed of a soda lake at this column, with no tower over it: the
     *  springs that have not built one yet, or whose water comes up too diffuse to. Asked for from play: vents more
     *  common away from the tufa, on the bottom. Read from the same spring field the groves grow on, so bare-bed vents
     *  cluster along the same fracture lines as the towers rather than scattering evenly over the bed: strong springs
     *  break through often, weak ones rarely, none where groundwater does not reach. {@code roll} is the column's own
     *  uniform draw, so the chunk that holds the column decides it. */
    public boolean bedVent(double x,double z,double roll) {
        double strength=spring(x,z);
        return strength>.15&&roll<BED_VENT_RATE*strength*strength;
    }
    /** Bare-bed vents per bed column at full spring strength: about two a chunk of bed on the strongest spring lines. */
    static final double BED_VENT_RATE=.009;
    /** The census's funnel over the grove sites whose centres fall in a block rectangle, inclusive, walked exactly as
     *  {@link #near} walks them: {sites, refused by the spring thinning, with no lake or shore to anchor to, refused by the
     *  deep-basin thinning, groves kept, spires drawn, spires off the lake and its shore band or on a channel or frozen
     *  ground, spires too short to stand, spires kept, and of the sites how many were the lakes' own spring lines}. For the
     *  report: which clause empties a lake. */
    public int[] funnel(int minX,int minZ,int maxX,int maxZ) {
        int[] f=new int[10];
        for(int pz=Math.floorDiv(minZ,PARENT);pz<=Math.floorDiv(maxZ,PARENT);pz++)
            for(int px=Math.floorDiv(minX,PARENT);px<=Math.floorDiv(maxX,PARENT);px++)
                for(int g=0;g<GROVES;g++) {
                    long h=Noise.mix(model.seed^SALT^px*0x9E3779B97F4A7C15L^pz*0x632BE59BD9B4E019L^g*0x85157AF5D66D8415L);
                    double gx=(px+Noise.unit(h))*PARENT,gz=(pz+Noise.unit(h^0x51ED27L))*PARENT;
                    if(gx<minX||gx>maxX||gz<minZ||gz>maxZ) continue;
                    f[0]++;
                    tally(grove(h,gx,gz,Integer.MIN_VALUE/2,Integer.MIN_VALUE/2,Integer.MAX_VALUE/2,Integer.MAX_VALUE/2,false),f);
                }
        // And the lakes' own spring lines in the rectangle, counted as sites that always pass the thinning.
        for(var site:springLines())
            if(site.x()>=minX&&site.x()<=maxX&&site.z()>=minZ&&site.z()<=maxZ) {
                f[0]++;f[9]++;
                tally(grove(site.hash(),site.x(),site.z(),Integer.MIN_VALUE/2,Integer.MIN_VALUE/2,Integer.MAX_VALUE/2,Integer.MAX_VALUE/2,true),f);
            }
        return f;
    }
    private static void tally(Grove grove,int[] f) {
        if(grove.refusal()>0) {f[grove.refusal()]++;return;}
        f[4]++;
        for(var drawn:grove.spires()) {
            f[5]++;
            if(drawn==null) f[6]++;
            else if(drawn.height()<SHORT) f[7]++;
            else f[8]++;
        }
    }
    /** A draw under this many blocks tall is not a tower and is not built. */
    static final int SHORT=3;
    /** What {@link #grove} decided of one grove site: the clause that refused it (1 spring, 2 no anchor, 3 deep), or 0 and
     *  its spires. */
    private record Grove(int refusal,List<Spire> spires) {}

    /** The widest horizontal extent a spire's blocks can reach from its base centre. */
    public static double extent(Spire s) {return Math.max(CORE,s.radius*SWELL)+(s.sand?SAND_KNOB:KNOB)+LEAN*(s.height()+1)+WANDER+.75;}
}
