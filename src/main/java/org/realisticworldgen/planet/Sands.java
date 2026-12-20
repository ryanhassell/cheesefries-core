package org.realisticworldgen.planet;

import java.util.*;

/** R228. What a beach's sand is made of, and so what colour it is.
 *
 *  The surf zone decides the GRADE of a shore — sand, cobble or bare rock (R167, {@link Shores#sediment}). This decides
 *  the MAKE-UP of the sand, from where its grains came from, and that is a mass balance the model can close with fields
 *  it already has:
 *
 *  1. TERRIGENOUS grain, weathered off the land and routed down the drainage graph to the sea. Each coarse cell yields
 *     sand in proportion to how fast its rock weathers, how wet it is and how steep ({@link SedimentTransport}'s own
 *     source term), with a grain make-up read from the rock units its stratigraphic column actually holds
 *     ({@link Lithology}): quartz from granite, gneiss and sandstone; dark basaltic grain from basalt, dolerite,
 *     breccia and arc lava; limestone clasts; and feldspar and rock fragments from everything. On the way down,
 *     the soft grains break up and the quartz does not: feldspar and lithics are worn away over tens of kilometres,
 *     basaltic grain and limestone over a few. That is sediment MATURITY, and it is why a long river out of granite
 *     country delivers nearly pure quartz while a short one delivers arkose. Vein quartz — the pebbles a crystalline
 *     basement sheds from its quartz veins — is carried as its own load, and only a real river brings it to the
 *     sea.
 *  2. BIOGENIC carbonate grain, grown on the shelf: shell, coral and algal debris, which a reef or a carbonate bank
 *     makes in warm, clear, nutrient-poor water and nowhere else ({@link OceanFloor#reefWater}, R042). Where the
 *     reef flat is exposed to the swell, it breaks up the red foraminifera living under the reef too (Bermuda).
 *  3. WAVES spread what arrives along the coast, so every outlet and every patch of reef feeds a stretch of shore
 *     that fades with distance, and a big river's load swamps the small streams beside its mouth.
 *
 *  A shore column's sand is then what dominates its supply: carbonate (white coral sand, or pink where the reef flat
 *  is exposed), basaltic grain (black sand, or green where a young basaltic cone stands within reach and sheds its
 *  olivine), vein-quartz pebbles near the mouth of a river draining quartz-veined crystalline rock (the Cape May
 *  diamonds of Delaware Bay), or quartz so mature the sand is white. Anything else is ordinary tan sand: the mixed,
 *  iron-stained, feldspar-bearing sand most beaches on Earth are made of.
 *
 *  Every share is a coarse field interpolated to the column, so a sand changes along a shore as its supply does;
 *  where one supply gives way to another the two interfinger over a dithered band rather than meeting on a line
 *  (R168). Derived from fields a restored planet rebuilds identically, so nothing here is saved, and nothing here
 *  moves a column: it only answers which sand a shore column is laid with. Pure Java, so the census and the surface
 *  pass ask the same question. */
public final class Sands {
    public enum Kind {TAN,BLACK,OLIVINE,CORAL,PINK,QUARTZ,PEBBLE}
    /** The shares and scores at a column, each 0..1, before the dithered choice. */
    public record Supply(double basalt,double carbonate,double quartz,double pebble,double pink,double cone) {}

    // --- grain make-up per rock unit, in Lithology.Unit order: sand yield, quartz, basaltic, carbonate, vein pebbles.
    // The remainder of the sand fraction is feldspar and rock fragments, the grains maturity wears away. ---
    private static final double[][] UNIT={
            // yield quartz basalt carbonate veins
            {1.0,.35,0,0,.8},   // GRANITE: a third quartz, the rest feldspar and mica; quartz veins
            {1.0,.08,0,0,.15},  // DIORITE: little quartz
            {.9,.02,.55,0,0},   // ANDESITE: dark arc lava, plagioclase and pyroxene
            {1.0,.30,0,0,1.0},  // GNEISS: banded quartz-feldspar with the most vein quartz of all
            {.8,.25,0,0,.6},    // DEEPSLATE: schist basement, quartz lenses and veins
            {.9,0,1.0,0,0},     // BASALT
            {.9,0,.95,0,0},     // DOLERITE
            {.6,.02,.5,0,0},    // TUFF: ash, half dark glass
            {.8,0,.7,0,0},      // BRECCIA: broken lava around a vent
            {.5,.03,0,.9,0},    // LIMESTONE: dissolves as much as it breaks; chert
            {.4,.02,0,.9,0},    // KARST
            {1.0,.90,0,0,.1},   // SANDSTONE: recycled, already mature quartz sand; conglomerate beds
            {1.0,.55,0,0,.05},  // RED_SANDSTONE: iron-coated and more feldspathic than a quartz sandstone
            {.12,.40,0,0,0},    // MUDSTONE: silt and clay the surf winnows offshore; almost no sand
            {.9,.40,0,.1,.5},   // CINNABAR: silica-carbonate, quartz-veined
            {1.0,.60,0,0,.1},   // GREYWACKE: never named by a column (R246), a grey, lithic-rich sandstone if one ever is
            // R393. The ophiolite's two rocks carry no quartz at all and shed dark ferromagnesian grain -- olivine and
            // serpentine -- which is where a green olivine beach's sand actually comes from. Serpentinite breaks down to
            // clay and grit more than to sand; the unaltered peridotite yields the olivine.
            {.5,0,.6,0,.05},    // SERPENTINITE
            {.8,0,.9,0,0},      // PERIDOTITE
            // pkg/rock. The evaporites shed almost no sand: gypsum and anhydrite are soft and wear to powder (gypsum dune sand, where a
            // basin has any, is its own thing, GypsumDunes), and halite dissolves in the first rain. Dolomite is limestone's harder
            // cousin: the same carbonate grain, a little less of it, because it dissolves and breaks less.
            {.3,0,0,0,0},       // GYPSUM
            {.2,0,0,0,0},       // ANHYDRITE
            {0,0,0,0,0},        // HALITE
            {.45,.03,0,.7,0}    // DOLOMITE
    };
    /** Transport lengths over which a grain is worn away, as a share of the planet's side: feldspar and lithic fragments,
     *  basaltic grain, limestone clasts, and vein-quartz pebbles, which are the hardest thing a river carries. A share
     *  and not metres, because every preset is a whole planet with its continents, plates and river systems drawn to
     *  its own size: the longest river on SMALL measures 4 km and on LARGE 59 km (seed 847), and each crosses the same
     *  share of its continent. In metres, no river on SMALL or MEDIUM could ever carry a sand far enough to mature it,
     *  and "a long river" would mean a thing only the largest planet has. Floodplain storage in hot wet air rots
     *  feldspar faster, which the routing adds on top. */
    static final double WEAR_LITHIC=.2,WEAR_BASALT=1/30.,WEAR_CARBONATE=1/40.,WEAR_PEBBLE=1;
    /** How far waves carry what arrives at the coast, in coarse cells, and the reach past which nothing is counted. */
    static final double LONGSHORE=1.8;
    /** Share of the soft grain a fully exposed beach grinds away. */
    static final double SURF=.5;
    /** How much a fully exposed beach enriches its pebbles over its sand by carrying the sand away. */
    static final double LAG=1;
    public static final int REACH=6;
    /** Biogenic carbonate made per shelf cell of ideal reef water, in the same units as a land cell's sand yield. A
     *  reef coast turns out far more sand per metre of shore than a hillside weathers, which is why a coral coast is
     *  white even beside a stream. */
    static final double REEF_YIELD=3.0;
    /** Deepest shelf that grows carbonate, in metres: the photic zone reef builders need. */
    public static final double REEF_DEPTH=30;
    /** Shares at which a supply takes the shore. Carbonate and basaltic grain are strongly coloured, so they need only
     *  to dominate. White quartz sand is the pure end of a quartz beach, and pebbles are a visible fraction long
     *  before they are a majority. */
    public static final double CARBONATE_BAR=.5,BASALT_BAR=.5,PEBBLE_BAR=.3,QUARTZ_BAR=.75;
    /** How near a young cone a black shore must be to be green: olivine is dense and settles out of the surf close
     *  to its source, so a green beach is a pocket beside the cone rather than a coast. */
    public static final double CONE_BAR=.7;
    /** How far past a young basaltic edifice's foot its olivine reaches the shore undiluted, and where it has faded out,
     *  in metres. Tuned (WP1-C) so olivine stays at most 10% of black-sand points: arc volcanoes stand on the coast, so
     *  only the pocket beside the cone is green. */
    public static final double CONE_FULL=400,CONE_REACH=1200;
    /** A small cinder cone feeds a shorter stretch of coast than a shield or stratovolcano. */
    private static final double CINDER_RANGE=.5;
    /** Crust age (0 at a spreading ridge) below which a cone is young enough to shed olivine, fading out by twice it. */
    public static final double CONE_AGE=.1;
    /** Hot wet weathering, 0..1: how much feldspar and old basaltic grain rots to clay where it stands. */
    static double chemical(double temperature,double moisture) {
        return Noise.smooth(Noise.clamp((temperature-.05)/.55,0,1))*Noise.smooth(Noise.clamp((moisture-.3)/.45,0,1));
    }
    /** How fresh a basaltic grain is, 0..1: young crust erupts it, and cold dry air keeps it black for longer. */
    static double fresh(double age,double rot) {
        double young=1-Noise.smooth(Noise.clamp((age-.1)/.3,0,1));
        return young+(1-young)*.35*(1-rot);
    }
    /** Nutrient for a reef: R042's productivity with its runoff term read from the rivers that actually reach this
     *  water instead of from distance to the shore. Productivity charges every cell beside a coast the full runoff
     *  term whether a river reaches it or not, which puts every coastal cell at .48 or more, past the .45 at which
     *  {@link OceanFloor#reefWater} gives nothing, so no coast on any preset could grow a reef; a real reef coast is
     *  exactly the stretch no river reaches. The upwelling, shelf and gyre terms are productivity's own. */
    static double nutrient(double upwelling,double runoff,double depth,double stream) {
        double lift=Math.max(0,upwelling);
        double shelf=1-Noise.smooth(Noise.clamp((depth-180)/420,0,1));
        double rivers=Noise.smooth(Noise.clamp(runoff/RUNOFF,0,1));
        return Noise.clamp(.52*lift+.30*rivers+.18*shelf-.34*Noise.smooth(Math.abs(stream)),0,1);
    }
    /** Accumulated flow, spread along the coast like the sediment, at which a river's water is turbid and fertile
     *  enough to shut a reef out entirely: a stream a few times a brook's. */
    static final double RUNOFF=40;
    /** Half-width of the dithered band two sands interfinger across, in share. */
    static final double DITHER=.07;

    private final PlanetGrid grid;
    private final long seed;
    private final float[] basalt,carbonate,quartz,pebble,pink,cone;

    /** The sands of a planet, built once on first use: one pass over the coarse grid, wasted on a planet nobody lays
     *  a beach on. Held beside the planet rather than in it, keyed weakly, so the planet stays as it was. */
    public static Sands of(PlanetModel planet) {
        var built=planet.derived(Sands.class);
        if(built!=null) return built;
        // A race can build this twice, which is wasted work and nothing worse: the answer is deterministic.
        built=new Sands(planet);
        return planet.derive(Sands.class,built);
    }

    Sands(PlanetModel planet) {
        this.grid=planet.grid;this.seed=planet.seed;
        int count=grid.count,sea=planet.config.seaLevel();
        double cellWidth=planet.config.cellWidth(),side=planet.config.side();
        // 1. Terrigenous grain routed down the drainage graph, upstream first.
        float[] quartzLoad=new float[count],lithicLoad=new float[count],basaltLoad=new float[count],
                limeLoad=new float[count],veinLoad=new float[count];
        var drainage=planet.drainage;
        // Upstream first: every land cell by its spill, highest first, which drainage guarantees falls along every path.
        // Packed as spill bits over index and sorted as primitives, since spill is never negative; a boxed index sort
        // cost twenty bytes a cell on the largest planet for no better answer.
        long[] order=new long[count];int land=0;
        for(int i=0;i<count;i++) if(planet.height(i)>sea) order[land++]=(long)Float.floatToIntBits(Math.max(0,drainage.spill(i)))<<32|i;
        Arrays.sort(order,0,land);
        // Outlets: land cells that hand their load to the sea.
        int[] outlets=new int[land];int outletCount=0;
        double river=5/planet.config.riverDensity();
        // A column's make-up depends only on its sequence, and there are eighteen: each is worked out once.
        var makes=new IdentityHashMap<Lithology.Unit[],double[]>();
        for(int k=0;k<land;k++) {
            int i=(int)order[land-1-k],to=drainage.downstream(i);
            double[] make=makes.computeIfAbsent(planet.lithology.sequence(i),units->make(units));
            double slope=to<0?0:Math.max(0,planet.height(i)-planet.height(to))/cellWidth;
            double source=planet.geology.weathering(i)*(.1+planet.moisture(i))*(1+Math.min(4,slope*12))*make[0];
            // Hot, wet ground rots feldspar to clay where it stands, leaving the quartz: the tropical route to a
            // quartz sand, and the reason a short river out of humid granite country can deliver one.
            double rot=chemical(planet.temperature(i),planet.moisture(i));
            // Basaltic grain is black only while it is fresh. Glass and pyroxene shattered off young lava are black;
            // the same grains weathered for long enough oxidise brown, and in hot wet air rot to clay like feldspar.
            double fresh=fresh(planet.age(i),rot);
            double dark=make[2]*fresh,weathered=make[2]*(1-fresh)*(1-rot);
            quartzLoad[i]+=source*make[1];basaltLoad[i]+=source*dark;limeLoad[i]+=source*make[3]*(1-.85*rot);
            lithicLoad[i]+=source*(Math.max(0,1-make[1]-make[2]-make[3])*(1-.5*rot)+weathered);
            veinLoad[i]+=source*make[4];
            if(to<0) continue;
            if(planet.height(to)<=sea) {outlets[outletCount++]=i;continue;}
            double length=cellWidth*Math.hypot(grid.x(to)-grid.x(i),grid.z(to)-grid.z(i));
            if(!(length>0)||length>3*cellWidth) length=cellWidth;
            quartzLoad[to]+=quartzLoad[i];
            lithicLoad[to]+=lithicLoad[i]*Math.exp(-length*(1+4*rot)/(WEAR_LITHIC*side));
            basaltLoad[to]+=basaltLoad[i]*Math.exp(-length/(WEAR_BASALT*side));
            limeLoad[to]+=limeLoad[i]*Math.exp(-length/(WEAR_CARBONATE*side));
            veinLoad[to]+=veinLoad[i]*Math.exp(-length/(WEAR_PEBBLE*side));
        }
        // 2 and 3. What reaches each cell near the coast, spread along it by the waves.
        order=null;
        float[] sumSoft=new float[count],sumBasalt=new float[count],sumQuartz=new float[count],sumVein=new float[count],
                sumReef=new float[count],sumExposed=new float[count];
        double[] kernel=new double[(2*REACH+1)*(2*REACH+1)];
        for(int dz=-REACH;dz<=REACH;dz++) for(int dx=-REACH;dx<=REACH;dx++) {
            double d=Math.hypot(dx,dz);
            kernel[(dz+REACH)*(2*REACH+1)+dx+REACH]=d>REACH?0:Math.exp(-d/LONGSHORE)*(1-Noise.smooth(Noise.clamp((d-(REACH-2))/2,0,1)));
        }
        float[] runoff=new float[count];
        for(int k=0;k<outletCount;k++) {
            int i=outlets[k];
            double soft=lithicLoad[i]+limeLoad[i];
            double flow=drainage.accumulation(i);
            // Pebbles come down a river, not off a hillside: only a real channel's outlet delivers them.
            double vein=flow>=river?veinLoad[i]:0;
            spread(grid,i,kernel,(cell,w)->{sumSoft[cell]+=w*soft;sumBasalt[cell]+=w*basaltLoad[i];sumQuartz[cell]+=w*quartzLoad[i];
                sumVein[cell]+=w*vein;runoff[cell]+=w*flow;});
        }

        var circulation=planet.circulation;var floor=planet.oceanFloor;var shoreForms=planet.shoreForms;
        var exposure=planet.coasts.exposureField();var stream=circulation.streamField();
        for(int s=0;s<count;s++) {
            double depth=sea-planet.height(s);
            if(depth<=0||depth>REEF_DEPTH) continue;
            double water=OceanFloor.reefWater(planet.temperature(s),nutrient(circulation.upwelling(s),runoff[s],depth,stream[s]));
            if(water<=0) continue;
            var province=floor.province(s);var cover=shoreForms.cover(s);
            double habitat=(1-Noise.smooth(Noise.clamp(depth/REEF_DEPTH,0,1)))
                    *(province==OceanFloor.Province.BANK?1.6:1)*(cover==ShoreForms.Cover.REEF?2.2:1);
            double made=REEF_YIELD*water*habitat;
            // Red foraminifera live on the reef and reach the beach where the swell breaks the reef flat up.
            double exposed=made*(cover==ShoreForms.Cover.REEF?1:Noise.smooth(Noise.clamp((exposure[s]-.45)/.35,0,1)));
            spread(grid,s,kernel,(cell,w)->{sumReef[cell]+=w*made;sumExposed[cell]+=w*exposed;});
        }
        basalt=new float[count];carbonate=new float[count];quartz=new float[count];pebble=new float[count];pink=new float[count];
        for(int c=0;c<count;c++) {
            // The surf keeps grinding what it is given: feldspar, rock fragments and limestone clasts wear away on an
            // exposed beach faster than quartz, so a beach is more mature than the river that fed it, the more so the
            // harder the swell works it.
            double all=sumQuartz[c]+sumBasalt[c]+sumSoft[c]*(1-SURF*exposure[c])+sumReef[c];
            if(!(all>1e-6)) continue;
            // A trickle of supply is not a beach's make-up: shares fade to nothing where almost nothing arrives.
            double present=Noise.smooth(Noise.clamp(all/.02,0,1));
            basalt[c]=(float)(present*sumBasalt[c]/all);
            carbonate[c]=(float)(present*sumReef[c]/all);
            quartz[c]=(float)(present*sumQuartz[c]/all);
            // The swash carries sand on along the coast and leaves pebbles where they came ashore, so an exposed beach
            // keeps a larger share of the pebbles it is given than of its sand: a lag, the more so the harder the swell.
            pebble[c]=(float)Math.min(1,present*sumVein[c]/all*(1+LAG*exposure[c]));
            pink[c]=sumReef[c]>0?(float)(sumExposed[c]/sumReef[c]):0;
        }
        // Young basaltic cones: a volcano or shield whose own ground is basalt sheds olivine onto the shore below it.
        cone=new float[count];
        if(EDIFICE_CONES) {
            // The real volcanoes (WP1-C): the landmark list is empty on every world, the edifices are what stands there.
            for(var e:planet.volcanoes.edifices()) {
                boolean cinder=e.kind()==Volcanoes.Kind.CINDER&&e.silica()<Volcanoes.SILICIC;
                if(!cinder&&e.kind()!=Volcanoes.Kind.SHIELD&&(e.kind()!=Volcanoes.Kind.STRATO||Volcanoes.silicic(e))) continue;
                int centre=grid.cellAt(e.x(),e.z());
                // The edifice's own youth, and the same crust-age fade the landmark rule had: olivine weathers first.
                double youth=e.youth()*(1-Noise.smooth(Noise.clamp((planet.age(centre)-CONE_AGE)/CONE_AGE,0,1)));
                if(youth<=0||!basaltic(planet,centre)) continue;
                if(cinder) {
                    // A cinder cone can be smaller than one cell. Keep its actual centre when measuring to the shore.
                    var p=grid.facePoint(e.x(),e.z());
                    paintCone(grid,cone,centre,(p.u()+1)*.5*grid.n-.5,(p.v()+1)*.5*grid.n-.5,
                            e.radius(),youth,cellWidth,CINDER_RANGE);
                } else paintCone(grid,cone,centre,grid.x(centre),grid.z(centre),e.radius(),youth,cellWidth,1);
            }
        } else {
            for(var site:planet.landmarks.sites()) {
                if(site.kind()!=Landmarks.Kind.VOLCANO&&site.kind()!=Landmarks.Kind.SHIELD) continue;
                // Olivine is the first mineral a basalt loses to weathering, so only a young cone still sheds it.
                double youth=1-Noise.smooth(Noise.clamp((planet.age(site.cell())-CONE_AGE)/CONE_AGE,0,1));
                if(youth<=0||!basaltic(planet,site.cell())) continue;
                paintCone(grid,cone,site.cell(),site.x(),site.z(),site.radius(),youth,cellWidth,1);
            }
        }
    }
    /** Test switch (WP1-C revert proof): false reads the landmark list as before the card. */
    static boolean EDIFICE_CONES=true;
    private static void paintCone(PlanetGrid grid,float[] cone,int from,double sx,double sz,double radius,double youth,double cellWidth,double range) {
        int face=grid.face(from);
        int reach=(int)Math.ceil((radius+CONE_REACH*range)/cellWidth)+1;
        int cx=(int)Math.round(sx),cz=(int)Math.round(sz);
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
            int x=cx+dx,z=cz+dz;
            if(outside(grid,x,z)) continue;
            int cell=grid.index(face,x,z);
            double metres=Math.hypot(x-sx,z-sz)*cellWidth-radius;
            double v=youth*(1-Noise.smooth(Noise.clamp((metres/range-CONE_FULL)/(CONE_REACH-CONE_FULL),0,1)));
            if(v>cone[cell]) cone[cell]=(float)v;
        }
    }
    private interface Sink {void add(int cell,double weight);}
    private static void spread(PlanetGrid grid,int from,double[] kernel,Sink sink) {
        int face=grid.face(from),x=grid.x(from),z=grid.z(from),side=2*REACH+1;
        for(int dz=-REACH;dz<=REACH;dz++) for(int dx=-REACH;dx<=REACH;dx++) {
            double w=kernel[(dz+REACH)*side+dx+REACH];
            if(w<=0||outside(grid,x+dx,z+dz)) continue;
            sink.add(grid.index(face,x+dx,z+dz),w);
        }
    }
    /** A bounded planet clamps an index past its edge onto the edge; that is not another cell, so it is skipped. */
    private static boolean outside(PlanetGrid grid,int x,int z) {
        return grid.config.topology()==PlanetConfig.Topology.BOUNDED&&(x<0||z<0||x>=grid.n||z>=grid.n);
    }
    /** Sand yield and make-up of a cell's rock: the mean over the units of its stratigraphic column. */
    private static double[] make(Lithology.Unit[] units) {
        double[] sum=new double[5];double yield=0;
        for(var unit:units) {
            double[] u=UNIT[unit.ordinal()];yield+=u[0];
            for(int k=1;k<5;k++) sum[k]+=u[0]*u[k];
        }
        double[] out=new double[5];out[0]=yield/units.length;
        for(int k=1;k<5;k++) out[k]=yield>0?sum[k]/yield:0;
        return out;
    }
    private static boolean basaltic(PlanetModel planet,int cell) {
        for(var unit:planet.lithology.sequence(cell)) if(unit==Lithology.Unit.BASALT||unit==Lithology.Unit.DOLERITE) return true;
        return false;
    }

    /** The shares at a block column, interpolated from the coarse fields. */
    public Supply supply(int blockX,int blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return new Supply(grid.interpolate(basalt,p.face(),p.u(),p.v()),grid.interpolate(carbonate,p.face(),p.u(),p.v()),
                grid.interpolate(quartz,p.face(),p.u(),p.v()),grid.interpolate(pebble,p.face(),p.u(),p.v()),
                grid.interpolate(pink,p.face(),p.u(),p.v()),grid.interpolate(cone,p.face(),p.u(),p.v()));
    }
    /** Which sand a shore column is laid with. */
    public Kind at(int blockX,int blockZ,double depth) {return choose(supply(blockX,blockZ),seed,blockX,blockZ,depth);}
    /** The choice itself: the first supply that dominates, each compared against its bar through a dither of two noises,
     *  37 and 11 blocks across, so where a share passes its bar the two sands interfinger in stretches along the shore
     *  rather than in speckle. {@code depth} is metres of water over the column, zero or less on land: pebbles are sorted
     *  onto the beach and the swash zone by the waves, and below it the bed is the quartz sand they came with. */
    public static Kind choose(Supply s,long seed,int blockX,int blockZ,double depth) {
        double d=DITHER*(.65*Noise.value(seed^0x5A4D5L,blockX/37.0,0,blockZ/37.0)+.35*Noise.value(seed^0x5A4D6L,blockX/11.0,0,blockZ/11.0));
        double e=DITHER*(.65*Noise.value(seed^0x5A4D7L,blockX/31.0,0,blockZ/31.0)+.35*Noise.value(seed^0x5A4D8L,blockX/9.0,0,blockZ/9.0));
        if(s.carbonate()+d>CARBONATE_BAR) return s.pink()+e>.5?Kind.PINK:Kind.CORAL;
        if(s.basalt()+d>BASALT_BAR) return s.cone()+e>CONE_BAR?Kind.OLIVINE:Kind.BLACK;
        if(s.pebble()+d>PEBBLE_BAR&&depth+10*e<PEBBLE_DEPTH) return Kind.PEBBLE;
        if(s.quartz()+d>QUARTZ_BAR) return Kind.QUARTZ;
        return Kind.TAN;
    }
    /** Deepest water, in metres, pebbles are sorted into: the swash and the breaker bar. */
    public static final double PEBBLE_DEPTH=2;
}
