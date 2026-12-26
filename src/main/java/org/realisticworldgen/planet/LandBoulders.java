package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** LB-1 (BOULDERS.md 2, 3.1, 3.4, 5.3, 5.4). The pure SITE LAW of the land boulders: where a loose rock body three to thirteen blocks
 *  across lies on dry ordinary ground, and how wide it is, from the planet model alone. No Minecraft, no blocks, no chunk: a chunk
 *  stage (LB-4) asks {@link #near} and lays what comes back; the body's shape is {@link BoulderBody}'s (LB-2) and its rock, ore and
 *  top are the rock law's (LB-3).
 *
 *  FOUR KINDS, each from the physical cause the model already holds, and the clauses MULTIPLIED so none carries a site alone:
 *  <ul>
 *  <li>ERRATIC: a block the ice carried and dropped. Ice-left ground {@code e = max(drift, neo)} ({@link PrairiePotholes#drift} and the
 *      same recipe at the youngest, densest belt just under today's glaciers, {@link #NEO_COOLING}) times gentle ground.</li>
 *  <li>ROCKFALL: blocks fallen off a cliff and rolled out onto its foot. A rise of {@link #MIN_RISE} blocks within
 *      {@link #WALK} blocks upslope with a step steeper than 1:1; the band runs from the foot out to {@link #SHADOW} times the rise.</li>
 *  <li>CORESTONE: the rounded cores jointed massive rock leaves when it rots to grus round them. Hard crystalline surface rock times
 *      coarse relief times warmth above the polar band times water (chemical weathering needs it).</li>
 *  <li>LAG: the hard remnant of a bed worn off the land. Any dry host column of low coarse relief, by climate.</li>
 *  </ul>
 *  SITES come from a thinned jittered lattice of {@link #CELL}-block cells (the whole cell jittered, acceptance capped at
 *  {@link #ACCEPT_CAP}) multiplied by a 700-block patchiness field, so no two walks agree and nothing sits in a row. The cell is
 *  hashed in its CANONICAL form (BOULDERS.md 5.4), so both chunks either side of a WRAPPED seam see the same site shifted by the side,
 *  and a CUBE site is never cut by a seam.
 *
 *  Every number a site holds is a function of the planet and the canonical cell. Random numbers are drawn from FIXED slots of the cell's
 *  hash, never from a running generator, so they are the same whether or not a column was read before them. */
public final class LandBoulders {
    /** The lattice cell, in blocks. Every planet side is a multiple of 64, so cell edges fall on every seam. */
    public static final int CELL=32;
    public static final int MIN_WIDTH=3,MAX_WIDTH=13;
    /** Area of one lattice cell in square kilometres. */
    public static final double CELL_KM2=CELL*(double)CELL/1.0e6;
    /** The most a cell's acceptance may be, whatever the density says (a thinned lattice, never a full one). */
    public static final double ACCEPT_CAP=.6;
    /** Ratio of the mean patchiness factor at its two extremes: factor = {@link #PATCH_FLOOR} + {@link #PATCH_SPAN} x P, P in [0,1]. */
    public static final double PATCH_FLOOR=.25,PATCH_SPAN=1.5,PATCH_WAVE=700;
    /** The youngest ice belt: the same recipe as the drift at this much cooling, densest, boosted and capped at 1. */
    public static final double NEO_COOLING=.10,NEO_BOOST=1.4;
    /** Rockfall: a rise of at least MIN_RISE blocks within WALK blocks upslope, a step steeper than 1:1 over STEP blocks, the run-out to SHADOW x the rise. */
    public static final double MIN_RISE=10,SHADOW=1.15;
    public static final int WALK=40,STEP=4,GRADIENT_REACH=20,FOOT_SLOPE_REACH=3;
    /** Coarse relief (metres) at which a cell may hold a cliff at all, and above which a lag stone is no longer laid. */
    public static final double CLIFF_RELIEF=25,LAG_RELIEF=150,LAG_RELIEF_FADE=40;
    /** Corestone: coarse relief ramp (low edge, full, full, high edge) and the moisture where weathering by water begins. */
    public static final double CORE_RELIEF_LOW=30,CORE_RELIEF_FULL=60,CORE_RELIEF_HIGH_FULL=220,CORE_RELIEF_HIGH=300;
    public static final double CORE_MOISTURE_LOW=.30,CORE_MOISTURE_FULL=.40;
    /** A group never spreads more than this far from its first body. */
    public static final double SPREAD=20;
    /** The slope refusal (LB-4b, lead decision 2026-10-27; narrows BOULDERS.md 3.5): a body may not stand taller over the model ground of its own footprint than
     *  its visible height plus this many blocks. A body whose centre is on a slope is buried uphill and stands as a wall downhill; this keeps the wall no taller than the rock itself. */
    public static final int SLOPE_WALL_SLACK=0;
    /** A body's box is at most {@code 2 x half(13)} blocks wide, so one body touches at most 2 x 2 chunks. */
    public static int half(int width) {return (int)Math.ceil(width/2.0+1.3);}
    /** Original full search span, retained for callers and for test jitter outside the owning cell. */
    public static final int REACH=16+2*28;

    private static final long SALT=0x10B01DE5C0DEL,K0=0x9E3779B97F4A7C15L,K1=0xC2B2AE3D27D4EB4FL,K2=0x165667B19E3779F9L,K3=0xD6E8FEB86659FD93L;

    public enum Kind {
        ERRATIC(2.2,80),ROCKFALL(2.4,450),CORESTONE(2.6,60),LAG(2.8,40);
        /** The width power law exponent and the sites per square kilometre at full weight. */
        public final double alpha,density;
        Kind(double alpha,double density) {this.alpha=alpha;this.density=density;}
    }
    /** Why a column cannot hold a body (BOULDERS.md 2.3). */
    public enum Refusal {SEA,WATER,CHANNEL,WETLAND,SAND,DUNES,GLACIER,ZONE,CLAIMED}
    /** What the ground at a point is, for the density table of 2.2. */
    public enum RegionClass {NONE,PLAINS,FOREST,DRIFT,UPLAND,CLIFF,DESERT,TUNDRA}

    /** The ground-level cliff a rockfall site lies below: where the foot is along the uphill unit direction, the rise, and the steepest
     *  step's mid height (the cliff's rock is read there). */
    public record Cliff(double foot,double rise,double ux,double uz,double footX,double footZ,double midX,double midZ,double midHeight) {
        /** How far out the band reaches from the foot. */
        public double reach() {return SHADOW*rise;}
    }
    /** One body: a box and a width. {@code t} is the share of the run-out band the body lies at (ROCKFALL; 0 elsewhere). */
    public record Body(long id,int member,Kind kind,int x,int z,int width,long seed,double t,int minX,int minZ,int maxX,int maxZ) {
        public boolean meets(int x0,int z0,int x1,int z1) {return maxX>=x0&&minX<=x1&&maxZ>=z0&&minZ<=z1;}
        Body at(int dx,int dz) {return new Body(id,member,kind,x+dx,z+dz,width,seed,t,minX+dx,minZ+dz,maxX+dx,maxZ+dz);}
    }
    /** One site: a single boulder or a group. {@code key} is the canonical cell's ordinal; {@code cliff} is set for ROCKFALL. */
    public record Site(long key,int face,int cx,int cz,Kind kind,int x,int z,long seed,double weight,Cliff cliff,List<Body> bodies) {
        public int maxWidth() {int w=0;for(var b:bodies) w=Math.max(w,b.width());return w;}
        Site at(int dx,int dz) {
            if(dx==0&&dz==0) return this;
            var moved=new ArrayList<Body>(bodies.size());
            for(var b:bodies) moved.add(b.at(dx,dz));
            Cliff c=cliff==null?null:new Cliff(cliff.foot(),cliff.rise(),cliff.ux(),cliff.uz(),cliff.footX()+dx,cliff.footZ()+dz,cliff.midX()+dx,cliff.midZ()+dz,cliff.midHeight());
            return new Site(key,face,cx,cz,kind,x+dx,z+dz,seed,weight,c,List.copyOf(moved));
        }
    }
    /** The four densities (sites per square kilometre, patchiness already in) at a point, and what they were read from. */
    public record Weights(Refusal refusal,double erratic,double rockfall,double corestone,double lag,double patch,double grade,
                          double downX,double downZ,Cliff cliff,Ecoregions.Zone zone) {
        public double total() {return erratic+rockfall+corestone+lag;}
        public double of(Kind kind) {return switch(kind) {case ERRATIC->erratic;case ROCKFALL->rockfall;case CORESTONE->corestone;case LAG->lag;};}
    }
    /** Knobs the guard tests turn to prove they fail when the rule they guard breaks; production is {@link #REAL}. */
    record Tuning(double alphaScale,double jitter,boolean fullAcceptance,boolean erraticField,double lagScale,boolean channelClause,boolean rawCell,boolean claims,boolean groups,boolean slope,boolean gully) {
        static final Tuning REAL=new Tuning(1,1,false,true,1,true,false,true,true,true,true);
        Tuning withAlphaScale(double v) {return new Tuning(v,jitter,fullAcceptance,erraticField,lagScale,channelClause,rawCell,claims,groups,slope,gully);}
        Tuning withJitter(double v) {return new Tuning(alphaScale,v,fullAcceptance,erraticField,lagScale,channelClause,rawCell,claims,groups,slope,gully);}
        Tuning withFullAcceptance(boolean v) {return new Tuning(alphaScale,jitter,v,erraticField,lagScale,channelClause,rawCell,claims,groups,slope,gully);}
        Tuning withErraticField(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,v,lagScale,channelClause,rawCell,claims,groups,slope,gully);}
        Tuning withLagScale(double v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,v,channelClause,rawCell,claims,groups,slope,gully);}
        Tuning withChannelClause(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,lagScale,v,rawCell,claims,groups,slope,gully);}
        Tuning withRawCell(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,lagScale,channelClause,v,claims,groups,slope,gully);}
        Tuning withClaims(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,lagScale,channelClause,rawCell,v,groups,slope,gully);}
        Tuning withGroups(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,lagScale,channelClause,rawCell,claims,v,slope,gully);}
        Tuning withSlope(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,lagScale,channelClause,rawCell,claims,groups,v,gully);}
        Tuning withGully(boolean v) {return new Tuning(alphaScale,jitter,fullAcceptance,erraticField,lagScale,channelClause,rawCell,claims,groups,slope,v);}
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int side,cells;
    private final PlanetConfig.Topology topology;
    private final Tuning tuning;
    private final boolean readsExclusions;
    /** Per coarse cell, filled lazily (NaN until read). Racing writers store the same value. */
    private final float[] erraticCell,coreCell;
    private final ConcurrentHashMap<Long,Optional<Site>> sites=new ConcurrentHashMap<>();
    /** RD-Z1g: a test that sets another body law ({@link BoulderBody#withLaw}) gets a site cache of its own per law, so a site (and its refusal decisions, which read the
     *  body) laid under that law is never read back by the real law. Empty on the game path. */
    private final ConcurrentHashMap<BoulderBody.Law,ConcurrentHashMap<Long,Optional<Site>>> lawSites=new ConcurrentHashMap<>();
    private static final int SITE_CACHE=16384;

    public static LandBoulders of(PlanetModel model) {
        var built=model.derived(LandBoulders.class);
        if(built!=null) return built;
        return model.deriveOnce(LandBoulders.class,()->new LandBoulders(model,Tuning.REAL));
    }
    private static final java.util.Map<PlanetModel,LandBoulders> UNSLOPED=java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** The law without the ground refusals, the slope refusal and the gully refusal (a mutant for the stage test's revert proofs; never used by the game). */
    public static LandBoulders withoutSlopeRefusal(PlanetModel model) {
        return UNSLOPED.computeIfAbsent(model,m->new LandBoulders(m,Tuning.REAL.withSlope(false).withGully(false)));
    }
    /** An instance under altered knobs, for the tests only. */
    static LandBoulders of(PlanetModel model,Tuning tuning) {return new LandBoulders(model,tuning,true);}
    /** LB-6 landing. A fresh instance that never reads the NOT-ANOTHER-FEATURE table ({@link #exclude}), for the tests only: the table is process-wide and
     *  whoever ran first in a JVM (the fabric tests call {@code LandBoulderRefusals.install()}) decided whether a counting test saw the refused sites or not,
     *  so a count that needs a fixed sample (the second-rock pick share) takes this law and no longer depends on the class order. The game always reads the table. */
    static LandBoulders withoutExclusions(PlanetModel model,Tuning tuning) {return new LandBoulders(model,tuning,false);}

    private LandBoulders(PlanetModel model,Tuning tuning) {this(model,tuning,true);}
    private LandBoulders(PlanetModel model,Tuning tuning,boolean readsExclusions) {
        this.readsExclusions=readsExclusions;
        this.model=model;grid=model.grid;seed=model.seed;side=model.config.side();cells=side/CELL;
        topology=model.config.topology();this.tuning=tuning;
        erraticCell=new float[grid.count];coreCell=new float[grid.count];
        Arrays.fill(erraticCell,Float.NaN);Arrays.fill(coreCell,Float.NaN);
    }

    // ------------------------------------------------------------------ widths
    /** The width of a body drawn by inverse CDF from {@code p(W) ~ W^-alpha} over 3..13 (BOULDERS.md 3.1). */
    public static int width(double alpha,double u) {
        double total=0;
        for(int w=MIN_WIDTH;w<=MAX_WIDTH;w++) total+=Math.pow(w,-alpha);
        double target=Noise.clamp(u,0,1-1e-12)*total,acc=0;
        for(int w=MIN_WIDTH;w<=MAX_WIDTH;w++) {
            acc+=Math.pow(w,-alpha);
            if(target<acc) return w;
        }
        return MAX_WIDTH;
    }
    /** The share of bodies at each width 3..13, in [0,1], for an exponent. */
    public static double[] widthShares(double alpha) {
        double[] out=new double[MAX_WIDTH-MIN_WIDTH+1];double total=0;
        for(int i=0;i<out.length;i++) {out[i]=Math.pow(MIN_WIDTH+i,-alpha);total+=out[i];}
        for(int i=0;i<out.length;i++) out[i]/=total;
        return out;
    }
    /** ROCKFALL sorting (3.4): the big blocks roll furthest, so the exponent falls from 2.6 at the foot to 1.8 at the band's outer edge. */
    public static double sortedAlpha(double t) {return 2.6-.8*Noise.clamp(t,0,1);}

    // ------------------------------------------------------------------ the cell fields (lazy, per coarse cell)
    /** Ice-left ground at a coarse cell: the larger of the drift and the youngest belt. */
    public static double erratic(PlanetModel model,int cell) {
        double d=PrairiePotholes.drift(model,cell);
        double t=model.temperature(cell),m=model.moisture(cell);
        double neo=0;
        if(Glaciation.accumulation(t,m,0)<PrairiePotholes.ICE_NOW) {
            double then=Glaciation.accumulation(t,m,NEO_COOLING);
            if(then>PrairiePotholes.DRIFT_BAR) neo=Noise.smooth(Noise.clamp((then-PrairiePotholes.DRIFT_BAR)/(PrairiePotholes.DRIFT_FULL-PrairiePotholes.DRIFT_BAR),0,1))
                    *(1-Noise.smooth(Noise.clamp(Glaciation.accumulation(t,m,0)/PrairiePotholes.ICE_NOW,0,1)));
        }
        return Math.max(d,Math.min(1,NEO_BOOST*neo));
    }
    private static final EnumSet<Lithology.Unit> CORE_ROCK=EnumSet.of(Lithology.Unit.GRANITE,Lithology.Unit.DIORITE,Lithology.Unit.GNEISS,
            Lithology.Unit.DOLERITE,Lithology.Unit.BASALT);
    /** Corestone country at a coarse cell: hard crystalline surface rock x coarse relief 30-300 m x warmth above the polar band x water. */
    public static double corestone(PlanetModel model,int cell) {
        var grid=model.grid;
        double h=model.height(cell);
        if(h<=model.config.seaLevel()) return 0;
        double relief=model.relief(cell);
        double up=Noise.smooth(Noise.clamp((relief-CORE_RELIEF_LOW)/(CORE_RELIEF_FULL-CORE_RELIEF_LOW),0,1))
                *(1-Noise.smooth(Noise.clamp((relief-CORE_RELIEF_HIGH_FULL)/(CORE_RELIEF_HIGH-CORE_RELIEF_HIGH_FULL),0,1)));
        if(up<=0) return 0;
        double wet=Noise.smooth(Noise.clamp((model.moisture(cell)-CORE_MOISTURE_LOW)/(CORE_MOISTURE_FULL-CORE_MOISTURE_LOW),0,1));
        if(wet<=0) return 0;
        var eco=model.ecoregions();
        double thermal=eco.thermal(grid.face(cell),grid.u(cell),grid.v(cell),h);
        double warm=Noise.smooth(Noise.clamp((thermal-Ecoregions.bandEdge(0))/.12,0,1));
        if(warm<=0) return 0;
        var unit=model.lithology.profile(cell,grid.face(cell),grid.u(cell),grid.v(cell)).at(h-4);
        if(!CORE_ROCK.contains(unit)) return 0;
        return up*wet*warm;
    }
    /** Bilinear read of a lazily filled cell field at a point, and the largest of the four cells it reads. */
    private double[] stencil(float[] cache,boolean erraticKind,double px,double pz) {
        var p=grid.facePoint(px,pz);
        double gx=(p.u()+1)*.5*grid.n-.5,gz=(p.v()+1)*.5*grid.n-.5;
        int ix=(int)Math.floor(gx),iz=(int)Math.floor(gz);
        double fx=gx-ix,fz=gz-iz;
        double v00=cellField(cache,erraticKind,grid.index(p.face(),ix,iz)),v10=cellField(cache,erraticKind,grid.index(p.face(),ix+1,iz));
        double v01=cellField(cache,erraticKind,grid.index(p.face(),ix,iz+1)),v11=cellField(cache,erraticKind,grid.index(p.face(),ix+1,iz+1));
        double value=(v00*(1-fx)+v10*fx)*(1-fz)+(v01*(1-fx)+v11*fx)*fz;
        return new double[]{value,Math.max(Math.max(v00,v10),Math.max(v01,v11))};
    }
    private double cellField(float[] cache,boolean erraticKind,int cell) {
        float v=cache[cell];
        if(Float.isNaN(v)) {v=(float)(erraticKind?erratic(model,cell):corestone(model,cell));cache[cell]=v;}
        return v;
    }
    /** The ice-left field at a point (bilinear in the coarse cells), 0..1. */
    public double erraticField(double x,double z) {return stencil(erraticCell,true,x,z)[0];}
    /** The corestone field at a point, 0..1. */
    public double coreField(double x,double z) {return stencil(coreCell,false,x,z)[0];}
    /** The patchiness factor at a point (mean about 1): so no two walks agree. */
    public double patch(double x,double z) {
        double p=Noise.clamp(.5+.6*Noise.value(seed^SALT^0x7A7C4L,x/PATCH_WAVE,0,z/PATCH_WAVE),0,1);
        return PATCH_FLOOR+PATCH_SPAN*p;
    }

    // ------------------------------------------------------------------ refusals (BOULDERS.md 2.3)
    /** The cheap refusals of a column: sea, water, channel, wetland, sand, dunes, ice, and a zone that is a marsh or the sea. Null if none. */
    Refusal cheapRefusal(PlanetModel.Sample s,int x,int z,Ecoregions.Zone[] zoneOut) {
        int sea=model.config.seaLevel();
        if(s.height()<=sea+1) return Refusal.SEA;
        if(Double.isFinite(s.water())) return Refusal.WATER;
        if(tuning.channelClause()&&s.channelDistance()<2.5) return Refusal.CHANNEL;
        if(s.wetland()>=Wetlands.BIOME_BAR) return Refusal.WETLAND;
        if(s.sand()>=.30) return Refusal.SAND;
        if(model.dunes().claims(x,(int)Math.floor(s.height()),z)) return Refusal.DUNES;
        if(Glaciers.of(model).at(x,z)!=null) return Refusal.GLACIER;
        var zone=model.ecoregions().at(x,z,s).zone();
        if(zoneOut!=null) zoneOut[0]=zone;
        if(zone==Ecoregions.Zone.MARSH||zone==Ecoregions.Zone.MANGROVE||zone==Ecoregions.Zone.WATER) return Refusal.ZONE;
        return null;
    }
    /** Whether a landform that claims its own biome stands on this ground (the biome source's cascade, minus the zoned answer). The
     *  authoritative check is the biome source's own, which LB-4 adds; these are the pure claims that can be asked from the planet. */
    boolean claimed(int x,int z,int y) {
        if(!tuning.claims()) return false;
        var m=model;
        return BlockFields.of(m).claims(x,y,z)||StonyDesert.of(m).claims(x,y,z)||Hyperarid.of(m).claims(x,y,z)
                ||StoneForests.of(m).claims(x,y,z)||RainbowMountains.of(m).claims(x,y,z)||Yardangs.of(m).claims(x,y,z)
                ||SlotCanyons.of(m).claims(x,y,z)||Oases.of(m).claims(x,y,z)
                ||ObsidianFlows.of(m).claims(x,y,z)||Lomas.of(m).claims(x,y,z)||PatternedGround.of(m).claims(x,y,z)
                ||Thermokarst.of(m).claims(x,y,z)||MudVolcanoes.of(m).claims(x,y,z)||PeatBogs.of(m).claims(x,y,z)
                ||Salars.of(m).claims(x,y,z)||GypsumDunes.of(m).claims(x,y,z)||Tiankengs.of(m).claims(x,y,z)
                ||Fynbos.of(m).claims(x,y,z)||Paramos.of(m).claims(x,y,z);
    }
    /** One line of the NOT-ANOTHER-FEATURE table (BOULDERS.md 2.3, 2.4): a feature that claims no biome says here where a body of this kind
     *  and width may not stand. A new feature adds one line with {@link #exclude}; LB-4 adds the bear den mouths, beaver colonies, termite
     *  mounds and the SURFACE-VARIETY lines (no ROCKFALL centre at fan rho < .75, doline, ledge and knob footprints). Pure predicates only. */
    public record Exclusion(String name,Test test) {
        @FunctionalInterface public interface Test {boolean excludes(PlanetModel model,Kind kind,int x,int z,int width);}
    }
    private static final List<Exclusion> EXCLUSIONS=new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Adds a line to the table, once per name. Call it from a static initialiser, before any site is asked for. */
    public static void exclude(String name,Exclusion.Test test) {
        for(var e:EXCLUSIONS) if(e.name().equals(name)) return;
        EXCLUSIONS.add(new Exclusion(name,test));
    }
    /** The names of the lines of the table, for the tests that prove each one is read. */
    public static List<String> exclusions() {return EXCLUSIONS.stream().map(Exclusion::name).toList();}
    /** The first line of the table that bars a body of this kind and width here, or null. */
    public String excludedBy(Kind kind,int x,int z,int width) {
        if(!readsExclusions) return null;
        for(var e:EXCLUSIONS) if(e.test().excludes(model,kind,x,z,width)) return e.name();
        return null;
    }
    /** Why this column cannot hold a body (host and dry-land rules of 2.3), or null if it can. */
    public Refusal refusalAt(int x,int z) {
        var s=model.column(x,z);
        var why=cheapRefusal(s,x,z,null);
        if(why!=null) return why;
        return claimed(x,z,(int)Math.floor(s.height()))?Refusal.CLAIMED:null;
    }
    /** Whether a body of this width centred here stands wholly on host ground: its centre and eight rim points. */
    public boolean hosts(int x,int z,int width) {
        if(refusalAt(x,z)!=null) return false;
        double r=width/2.0+1;
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4+.3927;
            int rx=x+(int)Math.round(Math.cos(a)*r),rz=z+(int)Math.round(Math.sin(a)*r);
            if(refusalAt(rx,rz)!=null) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ the weights of a point
    /** Climate factor of a LAG stone by the column's formation (2.1). */
    static double lagClimate(Ecoregions.Zone zone) {
        return switch(zone) {
            case WARM_DESERT,HOT_DESERT,BADLANDS -> .25;
            case WARM_SCRUB,HOT_THORN -> .6;
            case WARM_SAVANNA,HOT_SAVANNA -> .8;
            case MONTANE_WOODLAND,MONTANE_SCRUB,MONTANE_SNOW,MONTANE_ROCK -> 1.2;
            case POLAR_FROST,POLAR_BARREN,POLAR_TUNDRA,POLAR_SHRUB,POLAR_MIRE -> .6;
            default -> 1.0;
        };
    }
    private static double gentle(double grade,double low,double gone) {return 1-Noise.smooth(Noise.clamp((grade-low)/(gone-low),0,1));}

    /** The densities at a point, with the cheap refusals applied (the biome-claim table is applied to accepted sites, {@link #hosts}). */
    public Weights weightsAt(double px,double pz) {
        int bx=(int)Math.floor(px),bz=(int)Math.floor(pz);
        var s=model.column(bx,bz);
        var zone=new Ecoregions.Zone[1];
        var why=cheapRefusal(s,bx,bz,zone);
        if(why!=null) return new Weights(why,0,0,0,0,0,0,0,0,null,zone[0]);
        double patch=patch(px,pz);
        double gx=(model.column(bx+FOOT_SLOPE_REACH,bz).height()-model.column(bx-FOOT_SLOPE_REACH,bz).height())/(2.0*FOOT_SLOPE_REACH);
        double gz=(model.column(bx,bz+FOOT_SLOPE_REACH).height()-model.column(bx,bz-FOOT_SLOPE_REACH).height())/(2.0*FOOT_SLOPE_REACH);
        double grade=Math.hypot(gx,gz);
        double dx=grade>1e-6?-gx/grade:0,dz=grade>1e-6?-gz/grade:0;
        int cell=grid.cellAt(px,pz);
        double relief=model.relief(cell);
        double e=tuning.erraticField()?erraticField(px,pz)*gentle(grade,.30,.45):gentle(grade,.30,.45);
        double erratic=Kind.ERRATIC.density*e*patch;
        double core=Kind.CORESTONE.density*coreField(px,pz)*gentle(grade,.90,1.30)*patch;
        double lagOk=1-Noise.smooth(Noise.clamp((relief-LAG_RELIEF)/LAG_RELIEF_FADE,0,1));
        double lag=Kind.LAG.density*tuning.lagScale()*lagClimate(zone[0])*lagOk*gentle(grade,.80,1.20)*patch;
        Cliff cliff=null;double rock=0;
        if(relief>=CLIFF_RELIEF&&grade<=.5) {
            cliff=cliff(px,pz,s);
            if(cliff!=null) {
                double t=cliff.foot()/cliff.reach();
                rock=Kind.ROCKFALL.density*(1-Noise.smooth(Noise.clamp((t-.5)/.5,0,1)))*patch;
            }
        }
        return new Weights(null,erratic,rock,core,lag,patch,grade,dx,dz,rock>0?cliff:null,zone[0]);
    }

    /** The cliff above a rockfall candidate, walked along the uphill direction in {@link #STEP}-block steps: 4 + 10 column reads. */
    private Cliff cliff(double px,double pz,PlanetModel.Sample s0) {
        int bx=(int)Math.floor(px),bz=(int)Math.floor(pz);
        double gx=(model.column(bx+GRADIENT_REACH,bz).height()-model.column(bx-GRADIENT_REACH,bz).height())/(2.0*GRADIENT_REACH);
        double gz=(model.column(bx,bz+GRADIENT_REACH).height()-model.column(bx,bz-GRADIENT_REACH).height())/(2.0*GRADIENT_REACH);
        double m=Math.hypot(gx,gz);
        if(m<.08) return null;
        double ux=gx/m,uz=gz/m;
        int steps=WALK/STEP;
        double[] h=new double[steps+1];h[0]=s0.height();
        for(int k=1;k<=steps;k++) h[k]=model.column((int)Math.floor(px+ux*STEP*k),(int)Math.floor(pz+uz*STEP*k)).height();
        int foot=-1;
        for(int k=0;k<steps;k++) if(h[k+1]-h[k]>=STEP) {foot=k;break;}
        if(foot<0) return null;
        int top=foot+1;
        for(int k=foot+1;k<=steps;k++) if(h[k]>h[top]) top=k;
        double rise=h[top]-h[foot];
        if(rise<MIN_RISE) return null;
        double foot0=STEP*(double)foot;
        if(foot0>SHADOW*rise) return null;
        int mid=foot;double best=-1;
        for(int k=foot;k<top;k++) if(h[k+1]-h[k]>best) {best=h[k+1]-h[k];mid=k;}
        double md=STEP*(mid+.5);
        return new Cliff(foot0,rise,ux,uz,px+ux*foot0,pz+uz*foot0,px+ux*md,pz+uz*md,(h[mid]+h[mid+1])/2);
    }

    /** What kind of ground a point is, for the density table of 2.2 (NONE where a body is refused). */
    public RegionClass regionClass(double px,double pz) {
        var w=weightsAt(px,pz);
        if(w.refusal()!=null) return RegionClass.NONE;
        return classOf(w,px,pz);
    }
    RegionClass classOf(Weights w,double px,double pz) {
        var zone=w.zone();
        if(w.rockfall()>0) return RegionClass.CLIFF;
        if(erraticField(px,pz)>=.5) return RegionClass.DRIFT;
        if(coreField(px,pz)>=.5) return RegionClass.UPLAND;
        if(zone==Ecoregions.Zone.WARM_DESERT||zone==Ecoregions.Zone.HOT_DESERT||zone==Ecoregions.Zone.BADLANDS) return RegionClass.DESERT;
        if(zone.lattice()&&zone.band==0) return RegionClass.TUNDRA;
        if(zone.forest()) return RegionClass.FOREST;
        return RegionClass.PLAINS;
    }

    // ------------------------------------------------------------------ the lattice (canonical cells, BOULDERS.md 5.4)
    private record Resolved(int face,int cx,int cz,int x0,int z0,int shiftX,int shiftZ) {}
    /** The canonical form of the raw lattice cell (ix, iz) of the block plane, or null if no ground is there. */
    private Resolved resolve(int ix,int iz) {
        switch(topology) {
            case BOUNDED -> {
                int half=cells/2;
                if(ix<-half||ix>=half||iz<-half||iz>=half) return null;
                return new Resolved(0,ix,iz,ix*CELL,iz*CELL,0,0);
            }
            case WRAPPED -> {
                int half=cells/2;
                int cx=Math.floorMod(ix+half,cells)-half,cz=Math.floorMod(iz+half,cells)-half;
                if(tuning.rawCell()) return new Resolved(0,ix,iz,cx*CELL,cz*CELL,(ix-cx)*CELL,(iz-cz)*CELL);
                return new Resolved(0,cx,cz,cx*CELL,cz*CELL,(ix-cx)*CELL,(iz-cz)*CELL);
            }
            default -> {
                int face=CubeAtlas.faceAt(side,ix*(double)CELL+CELL/2.0,iz*(double)CELL+CELL/2.0);
                if(face<0) return null;
                int ox=(int)CubeAtlas.originX(side,face),oz=(int)CubeAtlas.originZ(side,face);
                return new Resolved(face,(ix*CELL-ox)/CELL,(iz*CELL-oz)/CELL,ix*CELL,iz*CELL,0,0);
            }
        }
    }
    private long cellOrdinal(int face,int cx,int cz) {return ((long)face<<52)^((long)(cx&0x3FFFFFF)<<26)^(cz&0x3FFFFFFL);}
    private long cellHash(int face,int cx,int cz) {
        return Noise.mix(seed^SALT^(face+1)*K0^cx*K1^cz*K2);
    }
    private static double unit(long base,int slot) {return Noise.unit(base+slot*K3);}
    private static double lerp(double a,double b,double t) {return a+(b-a)*t;}

    /** The site of the raw lattice cell (ix, iz) -- cells ix and ix + side/32 are the same cell on a WRAPPED planet -- or empty. Positions
     *  are in the plane the caller asked from (shifted by the side on the far copy of a WRAPPED planet). */
    public Optional<Site> cell(int ix,int iz) {
        var r=resolve(ix,iz);
        if(r==null) return Optional.empty();
        long key=cellOrdinal(r.face(),r.cx(),r.cz());
        var law=BoulderBody.overrideLaw();
        var cache=law==null?sites:lawSites.computeIfAbsent(law,l->new ConcurrentHashMap<>());
        var found=cache.get(key);
        if(found==null) {
            found=Optional.ofNullable(build(r));
            if(cache.size()>SITE_CACHE) cache.clear();
            cache.put(key,found);
        }
        return found.map(s->s.at(r.shiftX(),r.shiftZ()));
    }
    // A production site starts in its raw CELL (including after a wrapped image shift).
    // group rejects centres beyond SPREAD. Add the largest box half-width and a block
    // for flooring/rounding at a cell boundary. REACH was a whole span, not padding per side.
    static int searchMargin(double jitter) {
        return jitter==1 ? (int)Math.ceil(SPREAD)+half(MAX_WIDTH)+1 : REACH;
    }

    /** Every site with a body whose box meets the rectangle (block coordinates, inclusive), in the plane of the rectangle. */
    public List<Site> near(int minX,int minZ,int maxX,int maxZ) {
        var out=new ArrayList<Site>();
        int margin=searchMargin(tuning.jitter());
        int i0=Math.floorDiv(minX-margin,CELL),i1=Math.floorDiv(maxX+margin,CELL);
        int j0=Math.floorDiv(minZ-margin,CELL),j1=Math.floorDiv(maxZ+margin,CELL);
        for(int iz=j0;iz<=j1;iz++) for(int ix=i0;ix<=i1;ix++) {
            var s=cell(ix,iz);
            if(s.isEmpty()) continue;
            for(var b:s.get().bodies()) if(b.meets(minX,minZ,maxX,maxZ)) {out.add(s.get());break;}
        }
        return out;
    }

    private Site build(Resolved r) {
        long base=cellHash(r.face(),r.cx(),r.cz());
        double j=tuning.jitter();
        double px=r.x0()+lerp(.5,unit(base,1),j)*CELL,pz=r.z0()+lerp(.5,unit(base,2),j)*CELL;
        double u0=unit(base,0);
        // The cheap gate: against the largest density the coarse cells round the point could give, before any column is read.
        int cell=grid.cellAt(px,pz);
        double relief=model.relief(cell);
        double bound=Kind.ERRATIC.density*stencil(erraticCell,true,px,pz)[1]+Kind.CORESTONE.density*stencil(coreCell,false,px,pz)[1]
                +(relief>=CLIFF_RELIEF-12?Kind.ROCKFALL.density:0)+(relief<=LAG_RELIEF+LAG_RELIEF_FADE?Kind.LAG.density*1.2*tuning.lagScale():0);
        if(!tuning.erraticField()) bound+=Kind.ERRATIC.density;
        double patch=patch(px,pz);
        if(!tuning.fullAcceptance()&&u0>=Math.min(ACCEPT_CAP,bound*patch*CELL_KM2)) return null;
        var w=weightsAt(px,pz);
        if(w.refusal()!=null) return null;
        double lambda=w.total()*CELL_KM2;
        if(!tuning.fullAcceptance()&&u0>=Math.min(ACCEPT_CAP,lambda)) return null;
        if(tuning.fullAcceptance()&&w.total()<=0) return null;
        double pick=unit(base,3)*w.total();
        Kind kind=Kind.LAG;double acc=0;
        for(var k:Kind.values()) {acc+=w.of(k);if(pick<acc) {kind=k;break;}}
        long siteSeed=Noise.mix(base^K1);
        var bodies=group(r,kind,siteSeed,px,pz,w);
        if(bodies.isEmpty()||bodies.get(0).member()!=0) return null;
        return new Site(cellOrdinal(r.face(),r.cx(),r.cz()),r.face(),r.cx(),r.cz(),kind,(int)Math.floor(px),(int)Math.floor(pz),siteSeed,w.of(kind),
                kind==Kind.ROCKFALL?w.cliff():null,List.copyOf(bodies));
    }

    // ------------------------------------------------------------------ groups (BOULDERS.md 3.4)
    private int draw(double u,double[] cdf) {
        for(int i=0;i<cdf.length;i++) if(u<cdf[i]) return i;
        return cdf.length-1;
    }
    private static final double[] ERRATIC_SPLIT={.60,.80,.92,1.0};            // members 0,1,2,3
    private static final double[] ROCKFALL_MEMBERS={.08,.25,.50,.78,.95,1.0};     // 0..5
    private static final double[] CORE_MEMBERS={0,.30,.60,.80,.90,.96,1.0};        // 0..6
    private static final double[] LAG_MEMBERS={.50,.675,.85,.95,1.0};              // 0..4
    private record Pos(double x,double z,int w,double t,int member) {}

    private List<Body> group(Resolved r,Kind kind,long siteSeed,double px,double pz,Weights w) {
        long ord=cellOrdinal(r.face(),r.cx(),r.cz());
        double a=kind.alpha*tuning.alphaScale();
        double t0=0;
        if(kind==Kind.ROCKFALL&&w.cliff()!=null) {t0=Noise.clamp(w.cliff().foot()/w.cliff().reach(),0,1);a=sortedAlpha(t0)*tuning.alphaScale();}
        int w0=width(a,unit(siteSeed,10));
        var placed=new ArrayList<Pos>();
        placed.add(new Pos(px,pz,w0,t0,0));
        int members=!tuning.groups()?0:switch(kind) {
            case ERRATIC -> draw(unit(siteSeed,11),ERRATIC_SPLIT)==0?0:1+draw(unit(siteSeed,12),new double[]{.5,.8,1.0});
            case ROCKFALL -> draw(unit(siteSeed,11),ROCKFALL_MEMBERS);
            case CORESTONE -> draw(unit(siteSeed,11),CORE_MEMBERS);
            case LAG -> draw(unit(siteSeed,11),LAG_MEMBERS);
        };
        double heading=unit(siteSeed,13)*Math.PI*2;
        double prevD=0;double prevOut=0;double prevW=w0;
        double hx=px,hz=pz;                                          // the train's running head (LAG)
        double latLeft=0,latRight=0;int lastLeftW=0,lastRightW=0;     // ROCKFALL: how far each side of the contour is filled
        for(int i=1;i<=members;i++) {
            long ms=Noise.mix(siteSeed^i*K2);
            double ua=unit(ms,0),ub=unit(ms,1),uc=unit(ms,2),ud=unit(ms,3),ue=unit(ms,4);
            double x,z,t=0;int wi;
            switch(kind) {
                case ERRATIC -> {
                    wi=Math.max(MIN_WIDTH,(int)Math.round(w0*lerp(.35,.80,ua)));
                    double d=i==1?Math.max(w0*lerp(1.0,2.2,ub),(w0+wi)/2.0+1.2):prevD+(prevW+wi)/2.0+lerp(1,2.5,ub);
                    d=Math.min(d,SPREAD-1);
                    double th=heading+(uc-.5)*1.0;
                    x=px+Math.cos(th)*d;z=pz+Math.sin(th)*d;prevD=d;prevW=wi;
                }
                case ROCKFALL -> {
                    var c=w.cliff();
                    double ux=c==null?Math.cos(heading):c.ux(),uz=c==null?Math.sin(heading):c.uz();
                    double out=prevOut+lerp(2,12,ub)*.40;
                    boolean left=ua<.5;
                    wi=width(sortedAlpha(c==null?1:Noise.clamp((c.foot()+out)/c.reach(),0,1))*tuning.alphaScale(),ud);
                    // along the foot contour: each side's blocks stack outward from the parent by their own widths
                    double lat=(left?-1:1)*(((left?latLeft:latRight)==0?w0/2.0:(left?latLeft:latRight)+prevHalf(left?lastLeftW:lastRightW))+wi/2.0*lerp(.75,1.15,uc)+lerp(0,1.0,ue));
                    if(left) {latLeft=Math.abs(lat);lastLeftW=wi;} else {latRight=Math.abs(lat);lastRightW=wi;}
                    x=px-ux*out-uz*lat;z=pz-uz*out+ux*lat;prevOut=out;
                    t=c==null?1:Noise.clamp((c.foot()+out)/c.reach(),0,1);
                }
                case CORESTONE -> {
                    wi=Math.max(MIN_WIDTH,(int)Math.round(w0*lerp(.35,.80,ua)));
                    double bx=px,bz=pz;boolean ok=false;double lastTh=0,lastD=0;
                    for(int attempt=0;attempt<4;attempt++) {
                        double th=unit(ms,10+attempt)*Math.PI*2,d=w0*lerp(.6,1.4,unit(ms,20+attempt));
                        lastTh=th;lastD=d;
                        double cx=px+Math.cos(th)*d,cz=pz+Math.sin(th)*d;
                        if(!ok&&farEnough(placed,cx,cz,wi,.55)) {ok=true;bx=cx;bz=cz;}
                    }
                    if(!ok) {                                           // push the last try out until it clears (no stacking)
                        double push=lastD;
                        while(!farEnough(placed,px+Math.cos(lastTh)*push,pz+Math.sin(lastTh)*push,wi,.55)&&push<SPREAD) push+=1;
                        bx=px+Math.cos(lastTh)*push;bz=pz+Math.sin(lastTh)*push;
                    }
                    x=bx;z=bz;
                }
                default -> {                                         // LAG: a train down the local slope
                    wi=Math.max(MIN_WIDTH,(int)Math.round(w0*lerp(.45,1.0,ua)));
                    double bend=(ub-.5)*.7;
                    if(i==1) heading=w.grade()>.03?Math.atan2(w.downZ(),w.downX()):heading;
                    heading+=bend;
                    double d=lerp(1.25,2.0,uc)*(prevW+wi)/2.0+lerp(0,1.5,ue);
                    hx+=Math.cos(heading)*d;hz+=Math.sin(heading)*d;prevW=wi;
                    x=hx;z=hz;
                }
            }
            if(Math.hypot(x-px,z-pz)>SPREAD) continue;
            placed.add(new Pos(x,z,wi,t,i));
        }
        var out=new ArrayList<Body>();
        for(var p:placed) {
            int bx=(int)Math.floor(p.x()),bz=(int)Math.floor(p.z());
            int h=half(p.w());
            int minX=bx-h,minZ=bz-h,maxX=bx+h-1,maxZ=bz+h-1;
            int member=p.member();
            if(!inside(r,minX,minZ,maxX,maxZ)) continue;
            if(!hosts(bx,bz,p.w())||excludedBy(kind,bx,bz,p.w())!=null) continue;
            long bodySeed=Noise.mix(siteSeed^(member+1)*K0);
            if(tuning.slope()&&tooSteep(kind,bx,bz,p.w(),bodySeed)) continue;
            if(tuning.gully()&&gullied(kind,bx,bz,p.w(),bodySeed)) continue;
            out.add(new Body(ord*8+member,member,kind,bx,bz,p.w(),bodySeed,p.t(),minX,minZ,maxX,maxZ));
        }
        return out;
    }
    /** The slope refusal (see {@link #SLOPE_WALL_SLACK}): the tallest standing height of the body's rock over the model ground of any column it would be laid on
     *  (a column whose rock top lies under the ground is buried, not laid) against its own visible height. Pure: the body law and the model ground only. */
    public boolean tooSteep(Kind kind,int x,int z,int width,long bodySeed) {
        var vox=BoulderBody.Voxels.of(BoulderBody.form(BoulderBody.Kind.valueOf(kind.name()),width,bodySeed));
        int sea=model.config.seaLevel();
        int foot=model.column(x,z).top(sea);
        int limit=vox.visibleHeight()+SLOPE_WALL_SLACK;
        for(var c:vox.footprint()) {
            int top=foot+vox.highest(c[0],c[1]);
            if(top-model.column(x+c[0],z+c[1]).top(sea)>limit) return true;
        }
        return false;
    }
    /** The stage's DRAPE (LandBoulderBlocks.DRAPE, asserted equal by LandBoulderBlockTests): a gap of this many blocks or less under a column's lowest voxel is seated, a larger drop leaves the column empty. */
    public static final int DRAPE_GAP=2;
    /** The gully refusal (LB-6c1, BOULDERS.md 6.5): a body on a hillside, laid on the model ground, may not leave a gully in its top, nor a bare column enclosed by its rock (RD-Z1f, {@link #holed}). Pure: the body law and the model ground only.
     *  The laid top map is the stage's: a footprint column is laid when its highest voxel stands over the ground (and its lowest is no more than {@link #DRAPE_GAP} over the seat), at its
     *  highest voxel; every other column of the footprint's bounding rectangle is its ground. A laid column standing 2 or more blocks over its own ground is a gully when, along its
     *  plan row or its plan column, some column on BOTH sides is at least one block higher (the uphill bank counts). This is the LB-4b trench rule, taken on the ground the body will
     *  really stand on: the body alone passes it with an empty outside (BoulderBodyTests), a hillside is what adds the bank. Such a body is refused, never laid in a changed form. */
    public boolean gullied(Kind kind,int x,int z,int width,long bodySeed) {
        var form=BoulderBody.form(BoulderBody.Kind.valueOf(kind.name()),width,bodySeed);
        var vox=BoulderBody.Voxels.of(form);
        var pre=vox.preRough();
        int i0=Integer.MAX_VALUE,i1=Integer.MIN_VALUE,k0=Integer.MAX_VALUE,k1=Integer.MIN_VALUE;
        for(var c:vox.footprint()) {i0=Math.min(i0,c[0]);i1=Math.max(i1,c[0]);k0=Math.min(k0,c[1]);k1=Math.max(k1,c[1]);}
        if(i0>i1) return false;
        int w=i1-i0+1,h=k1-k0+1,sea=model.config.seaLevel();
        int foot=model.column(x,z).top(sea);
        int[][] ground=new int[w][h];
        for(int i=0;i<w;i++) for(int k=0;k<h;k++) ground[i][k]=model.column(x+i0+i,z+k0+k).top(sea);
        // LB-6c2b (BOULDERS.md 6.1, D1): STRICT on the body before the rough pass (the LB-4e rule, full force), AND the roughDips bars on the final laid map; either refuses.
        int[][] v=new int[w][h];boolean[][] mine=new boolean[w][h];
        lay(form,pre,i0,k0,w,h,foot,ground,v,mine);
        for(int k=0;k<h;k++) for(int i=0;i<w;i++) if(mine[i][k]) {
            boolean l=false,r=false,u=false,d=false;
            for(int a=0;a<i;a++) if(v[a][k]>v[i][k]) {l=true;break;}
            for(int a=i+1;a<w;a++) if(v[a][k]>v[i][k]) {r=true;break;}
            if(l&&r) return true;
            for(int a=0;a<k;a++) if(v[i][a]>v[i][k]) {u=true;break;}
            for(int a=k+1;a<h;a++) if(v[i][a]>v[i][k]) {d=true;break;}
            if(u&&d) return true;
        }
        if(vox==pre) return holed(form,i0,k0,w,h,ground,v);
        // the rough body carries dips of one block by design: no dip deeper than 1, no dip component over 6 cells, dip cells at most 15% of the body's own columns (BoulderSolidRules.roughDips)
        lay(form,vox,i0,k0,w,h,foot,ground,v,mine);
        boolean[][] notMine=new boolean[w][h];int own=0;
        for(int i=0;i<w;i++) for(int k=0;k<h;k++) {notMine[i][k]=!mine[i][k];if(mine[i][k]) own++;}
        return BoulderBody.badDips(v,notMine,w,h,own)!=null||holed(form,i0,k0,w,h,ground,v);
    }
    /** The enclosed-column rule (RD-Z1f, BoulderSolidRules.enclosedColumns taken on the laid map): a column of the footprint rectangle the body leaves bare (its laid top is no higher than its ground)
     *  that the rectangle's border does not reach through bare columns (4-connected) is a hole in a ring of rock. Joint-gap columns are passable and are not counted. The body is refused, never reshaped. */
    private static boolean holed(BoulderBody.Form form,int i0,int k0,int w,int h,int[][] ground,int[][] v) {
        boolean[][] open=new boolean[w][h],seen=new boolean[w][h];
        for(int i=0;i<w;i++) for(int k=0;k<h;k++) open[i][k]=v[i][k]<=ground[i][k]||BoulderBody.inJointGap(form,i0+i,k0+k);
        var q=new java.util.ArrayDeque<int[]>();
        for(int i=0;i<w;i++) for(int k=0;k<h;k++) if((i==0||k==0||i==w-1||k==h-1)&&open[i][k]) {seen[i][k]=true;q.add(new int[]{i,k});}
        int[][] d={{1,0},{-1,0},{0,1},{0,-1}};
        while(!q.isEmpty()) {
            var c=q.poll();
            for(var o:d) {
                int i=c[0]+o[0],k=c[1]+o[1];
                if(i<0||k<0||i>=w||k>=h||seen[i][k]||!open[i][k]) continue;
                seen[i][k]=true;q.add(new int[]{i,k});
            }
        }
        for(int i=0;i<w;i++) for(int k=0;k<h;k++) if(v[i][k]<=ground[i][k]&&!BoulderBody.inJointGap(form,i0+i,k0+k)&&!seen[i][k]) return true;
        return false;
    }
    /** Lays {@code vox} on {@code ground} into {@code v} (the laid top map) and {@code mine} (the columns the body owns and the rule judges). */
    private static void lay(BoulderBody.Form form,BoulderBody.Voxels vox,int i0,int k0,int w,int h,int foot,int[][] ground,int[][] v,boolean[][] mine) {
        for(int i=0;i<w;i++) for(int k=0;k<h;k++) {
            int g=ground[i][k];
            v[i][k]=g;mine[i][k]=false;
            int lo=vox.lowest(i0+i,k0+k),hi=vox.highest(i0+i,k0+k);
            if(lo==BoulderBody.NONE||hi==BoulderBody.NONE) continue;
            if(foot+hi<=g||(foot+lo>g+1&&foot+lo-g-1>DRAPE_GAP)) continue;      // buried, or a drop under the body: the stage leaves the column to the ground
            v[i][k]=foot+hi;
            mine[i][k]=foot+hi-g>=2&&hi>=0&&!BoulderBody.inJointGap(form,i0+i,k0+k);
        }
    }
    private static double prevHalf(int w) {return w/2.0;}
    private static boolean farEnough(List<Pos> placed,double x,double z,int w,double share) {
        for(var p:placed) if(Math.hypot(x-p.x(),z-p.z())<share*(w+p.w())) return false;
        return true;
    }
    /** Whether a body's box lies wholly on ground: inside the border (BOUNDED) and not cut by a seam (CUBE). */
    private boolean inside(Resolved r,int minX,int minZ,int maxX,int maxZ) {
        return switch(topology) {
            case BOUNDED -> minX>=-side/2&&minZ>=-side/2&&maxX<side/2&&maxZ<side/2;
            case WRAPPED -> true;
            case CUBE -> CubeAtlas.containsBox(side,minX,minZ,maxX,maxZ);
        };
    }
}
