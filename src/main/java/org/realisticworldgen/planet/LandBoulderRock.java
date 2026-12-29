package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import org.realisticworldgen.planet.BoulderBody.Voxels;
import org.realisticworldgen.planet.LandBoulders.Body;
import org.realisticworldgen.planet.LandBoulders.Kind;
import org.realisticworldgen.planet.LandBoulders.Site;
import org.realisticworldgen.planet.Lithology.Unit;

/** LB-3 (BOULDERS.md 3.6, 4.1, 4.2, 4.3). The pure ROCK, ORE and TOPS law of the land boulders: what a body is made of, which blocks of it
 *  are ore, and which of its flat top cells carry grass or moss. No Minecraft, no chunk, no blocks: the answers are lithology units and
 *  small enums a chunk stage (LB-4) maps to vanilla blocks, and every answer is a function of the planet and the canonical site only.
 *
 *  ROCK, one per SITE ("I'd rather them be different"), from the physical cause of the kind:
 *  <ul>
 *  <li>ERRATIC: from up-ice. The site's coarse cell is walked up the ascent of the glacial-maximum ice ({@link Glaciation#accumulation} at
 *      {@link Glaciation#MAXIMUM_COOLING}) for 1.5-12 km (four hashed classes), stopping at the ice divide or after {@link #MAX_STEPS} steps; the rock is that
 *      cell's {@link Glaciers#erratic}, so a drift erratic and a tongue erratic of one ice are one rock.</li>
 *  <li>LAG: the first boulder-forming unit in the column's OWN profile ABOVE its ground, at ground + 6, + 12 ... + 90 (the beds the land has lost).</li>
 *  <li>ROCKFALL: the cliff's rock, the profile at the steepest step's mid height. CORESTONE: the local rock.</li>
 *  <li>FALLBACK for ERRATIC and LAG: a unit that is not boulder-forming or looks like the ground takes the contrast table 85% of the time and keeps
 *      the local rock 15% (the "same strata, rarely").</li>
 *  </ul>
 *  Units that are soluble or weak (rank 0) are never a boulder. BASALT bodies are smooth_basalt (basalt's sides are a column texture and read as
 *  a pillar, not a rock): {@link Rock#smoothBasalt}.
 *
 *  ORE: iron in dark and old rock, copper in granite-like rock and red sandstone, on W &gt;= 5 bodies of a host rock, {@link #ORE_SHARE} of them, in
 *  1 + W/5 clusters grown by a hashed six-neighbour walk, half the clusters seeded on the surface shell and half at depth 2 or more, never on a top
 *  cell. MOSS TOPS (LB-4d patch law, BOULDERS.md 3.2; LB-6d 6.4): the top voxel of each chosen column BECOMES the rock's moss-topped block (no voxel is
 *  added or removed, no carpet), on the forest bodies and on the big wet open-country ones, never over a RIM: a patch is grown from an outer lip (a column
 *  that falls off the body) and drapes inward, so the moss always has bare rock above or beside it and never a bare ring round it.
 *
 *  Random numbers are read from fixed slots of a body's or site's seed, never from a running generator, so a branch that is not taken cannot shift
 *  the numbers of one that is. */
public final class LandBoulderRock {
    /** The most steps an up-ice walk takes. */
    public static final int MAX_STEPS=64;
    /** The glacial-maximum accumulation saturates at 1 over an ice sheet, so there the ascent is a plateau: between two saturated cells the walk goes on
     *  up the ground instead (an ice divide sits on the high ground), and stops only when neither the ice nor the ground rises. */
    static final double PLATEAU=1e-9,ICE_SATURATED=1-1e-9;
    /** Transport distance classes in blocks (1.5 to 12 km) and their cumulative shares. */
    static final double[] DISTANCE={1500,3000,6000,12000},DISTANCE_CDF={.40,.70,.90,1};
    /** Of the sites whose found unit is unusable, the share that keep the local rock (same strata, rarely). */
    public static final double KEEP_LOCAL=.15;
    /** Boulders with ore: the share of W >= 5 bodies of a host rock, and the width below which there is none. */
    public static final double ORE_SHARE=.15;
    public static final int ORE_MIN_WIDTH=5;
    /** Ore blocks as a share of the body's voxels, and the voxels of one cluster. */
    public static final double ORE_MIN_SHARE=.015,ORE_MAX_SHARE=.06;
    public static final int CLUSTER_MIN=3,CLUSTER_MAX=8;
    /** Open-country moss (the old grass rule, minus flat): bodies this wide or wider, not forest, wet enough, not dry; the share of those that carry it
     *  (LB-5's funnel: 12.1% of bodies are W &gt;= 7 and about 76% of those wet; forest bodies leave this rule, so .65 keeps open moss at 2-5% of all bodies). */
    public static final int OPEN_MIN_WIDTH=7;
    public static final double OPEN_SHARE=.65,OPEN_MOISTURE=.35;
    /** Carpet cover of the top faces: forest and open ranges, the most a body ever shows, and the outer-lip share the patch may take (BOULDERS.md 3.2). */
    public static final double FOREST_COVER_LOW=.40,FOREST_COVER_HIGH=.85,OPEN_COVER_LOW=.35,OPEN_COVER_HIGH=.70,COVER_MAX=.85;
    public static final double LIP_MAX=.60,LIP_MIN=.20;
    /** LB-6e second rock: the share of W &gt;= 5 bodies PICKED by hash (the kept share is lower, the visible-share bar refuses some), the narrowest body, and the bar on the second rock's share of the visible voxels. */
    public static final double SECOND_PICK=.25;
    public static final int SECOND_MIN_WIDTH=5;
    public static final double SECOND_SHARE_MIN=.15,SECOND_SHARE_MAX=.45;
    /** LB-6r: a DYKE is a band, so past about a third of the visible voxels it reads as two piles pushed together (the judge's ERRATIC W9 granite + dolerite at .42): its bar is lower than a contact's, which stays {@link #SECOND_SHARE_MAX}. */
    public static final double DYKE_SHARE_MAX=.30;
    /** LB-6r: a body is refused its second rock when either rock leaves an exposed component (26-connected shell voxels of that rock) under this many cells: a lone cube pasted on a face. */
    public static final int SECOND_MIN_COMPONENT=4;
    /** The highest visible share a second rock of this form may have. */
    public static double shareMax(SecondForm form) {return form==SecondForm.DYKE?DYKE_SHARE_MAX:SECOND_SHARE_MAX;}
    /** The share of forest bodies that carry moss tops. */
    public static final double MOSS_SHARE=.55;

    /** Where a rock came from. */
    public enum Origin {UP_ICE,LOST_BED,CLIFF,LOCAL,CONTRAST,SAME}

    /** The rock of a site. {@code source} is the provenance coarse cell of an ERRATIC (-1 for the others). */
    public record Rock(Unit unit,Unit ground,Origin origin,int source) {
        /** BASALT bodies are smooth_basalt (BOULDERS.md 4.1). */
        public boolean smoothBasalt() {return unit==Unit.BASALT;}
        /** Whether the boulder looks like another rock than the ground it stands on. */
        public boolean different() {return look(unit)!=look(ground);}
    }
    /** A dressed body: its rock, its voxels, the ore it holds ({@code oreKind}, null when none) and the voxels that are that ore, and the moss-topped cells (LB-6d: the
     *  packed top VOXEL of a column, inside the body, which the stage lays as that rock's moss-topped block). Keys are
     *  {@link BoulderBody#pack}ed body-local cells. The law never touches the voxel set: rock stays rock, a mossed cell is the same cell in another block. */
    public record Dressing(Rock rock,Voxels voxels,Deposits.Ore oreKind,Set<Long> oreCells,Set<Long> mossTops,boolean mossed,int ore,boolean oreOnFace,boolean forest,
                           SecondRock second) {}
    /** LB-6e (BOULDERS.md 6.2): the second rock of a body. {@code picked} is the hash pick (25% of W &gt;= 5 bodies); {@code unit} and {@code cells} are set only when the second rock was KEPT, that is when
     *  its share of the visible voxels fell inside {@link #SECOND_SHARE_MIN} .. {@link #shareMax} (and neither rock leaves an exposed component under {@link #SECOND_MIN_COMPONENT} cells); {@code share} is that visible share (0 when not picked). The cells are body-local packed voxels
     *  (the contact's upper side or the dyke's band), never ore, never the seat under the body. */
    public record SecondRock(boolean picked,Unit unit,SecondForm form,Set<Long> cells,double share) {
        static final SecondRock NONE=new SecondRock(false,null,SecondForm.NONE,Set.of(),0);
        public boolean kept() {return unit!=null&&!cells.isEmpty();}
    }
    /** How a second rock sits in its body: across a plane that cuts the top off, or as a steep band. */
    public enum SecondForm {NONE,CONTACT,DYKE}
    /** A rock's second rock and the form they meet in. */
    public record Pair(Unit second,SecondForm form) {}
    record Info(Rock rock,Ecoregions.Zone zone,double moisture) {}

    /** The second-rock knobs: a factor on the pick share (4 picks every W &gt;= 5 body), whether the visible-share bar is applied, whether the pair is the site's (off: drawn per body), whether the
     *  ore keeps out of the second rock's cells, the narrowest body. Production is {@link #REAL}. */
    record Second(double pickScale,boolean shareCheck,boolean sitePair,boolean oreFilter,int minWidth,boolean componentCheck,boolean loneFlip) {
        static final Second REAL=new Second(1,true,true,true,SECOND_MIN_WIDTH,true,true);
        Second withPickScale(double v) {return new Second(v,shareCheck,sitePair,oreFilter,minWidth,componentCheck,loneFlip);}
        Second withShareCheck(boolean v) {return new Second(pickScale,v,sitePair,oreFilter,minWidth,componentCheck,loneFlip);}
        Second withSitePair(boolean v) {return new Second(pickScale,shareCheck,v,oreFilter,minWidth,componentCheck,loneFlip);}
        Second withOreFilter(boolean v) {return new Second(pickScale,shareCheck,sitePair,v,minWidth,componentCheck,loneFlip);}
        Second withMinWidth(int v) {return new Second(pickScale,shareCheck,sitePair,oreFilter,v,componentCheck,loneFlip);}
        Second withComponentCheck(boolean v) {return new Second(pickScale,shareCheck,sitePair,oreFilter,minWidth,v,loneFlip);}
        /** LB-6s2: whether an exposed second-rock cell with no second-rock face neighbour in the shell is flipped back to the primary rock (off: the cube stays, the revert proof). */
        Second withLoneFlip(boolean v) {return new Second(pickScale,shareCheck,sitePair,oreFilter,minWidth,componentCheck,v);}
    }
    /** Knobs the guard tests turn to prove they fail when the rule they guard breaks; production is {@link #REAL}. */
    record Tuning(boolean differentRock,int erraticDepth,boolean hostCheck,boolean shellSeeds,boolean forestCheck,boolean stepTest,boolean rankFilter,
                  double openScale,double forestScale,double oreScale,boolean interiorTopsOnly,Second second) {
        static final Tuning REAL=new Tuning(true,14,true,true,true,true,true,1,1,1,false,Second.REAL);
        Tuning withSecond(Second v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,v);}
        Tuning withDifferentRock(boolean v) {return new Tuning(v,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withErraticDepth(int v) {return new Tuning(differentRock,v,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withHostCheck(boolean v) {return new Tuning(differentRock,erraticDepth,v,shellSeeds,forestCheck,stepTest,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withShellSeeds(boolean v) {return new Tuning(differentRock,erraticDepth,hostCheck,v,forestCheck,stepTest,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withForestCheck(boolean v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,v,stepTest,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withStepTest(boolean v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,v,rankFilter,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withRankFilter(boolean v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,v,openScale,forestScale,oreScale,interiorTopsOnly,second);}
        /** A factor on the open, forest and ore shares (the tally gate's revert proofs; production is 1). */
        Tuning withOpenScale(double v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,v,forestScale,oreScale,interiorTopsOnly,second);}
        Tuning withForestScale(double v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,openScale,v,oreScale,interiorTopsOnly,second);}
        Tuning withOreScale(double v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,openScale,forestScale,v,interiorTopsOnly,second);}
        /** The exact LB-4/4b cause, put back: the moss lies only on {@link Voxels#topCells()} (every one ringed by a lower-or-equal outline column) and takes any patch. */
        Tuning withInteriorTopsOnly(boolean v) {return new Tuning(differentRock,erraticDepth,hostCheck,shellSeeds,forestCheck,stepTest,rankFilter,openScale,forestScale,oreScale,v,second);}
    }

    private static final long K0=0x9E3779B97F4A7C15L,K1=0xC2B2AE3D27D4EB4FL,K2=0x165667B19E3779F9L,SALT=0x10B0C0DE7A11L;
    private static final int INFO_CACHE=8192;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final Tuning tuning;
    private final int side,half,sea;
    private final boolean wrapped;
    private final ConcurrentHashMap<Long,Integer> provenance=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long,Info> infos=new ConcurrentHashMap<>();

    public static LandBoulderRock of(PlanetModel model) {
        var built=model.derived(LandBoulderRock.class);
        if(built!=null) return built;
        return model.deriveOnce(LandBoulderRock.class,()->new LandBoulderRock(model,Tuning.REAL));
    }
    /** An instance under altered knobs, for the tests only. */
    static LandBoulderRock of(PlanetModel model,Tuning tuning) {return new LandBoulderRock(model,tuning);}

    private LandBoulderRock(PlanetModel model,Tuning tuning) {
        this.model=model;this.tuning=tuning;grid=model.grid;
        side=model.config.side();half=side/2;sea=model.config.seaLevel();
        wrapped=model.config.topology()==PlanetConfig.Topology.WRAPPED;
    }

    // ------------------------------------------------------------------ ranks and looks
    /** Boulder-forming rank (4.1): 5 the hard crystalline and quartz rocks, 4 the dark and old ones, 3 the rest that can stand, 0 never a boulder. */
    public static int rank(Unit unit) {
        return switch(unit) {
            case SANDSTONE,GRANITE,DIORITE,GNEISS,DOLERITE -> 5;
            case BASALT,ANDESITE,GREYWACKE,DEEPSLATE -> 4;
            case PERIDOTITE,SERPENTINITE,TUFF,BRECCIA,RED_SANDSTONE,LIMESTONE,DOLOMITE -> 3;
            default -> 0;
        };
    }
    public static boolean forming(Unit unit) {return rank(unit)>=3;}
    /** The unit a player sees: grey sandstone is painted as vanilla's plain stone, the same block as gneiss. */
    public static Unit look(Unit unit) {return unit==Unit.GREYWACKE?Unit.GNEISS:unit;}

    // ------------------------------------------------------------------ the contrast table (4.1)
    private record Row(Unit[] to,double[] pct) {}
    private static final Row GREY=new Row(new Unit[]{Unit.GRANITE,Unit.DIORITE,Unit.DEEPSLATE},new double[]{45,30,25});
    private static final Row ON_GRANITE=new Row(new Unit[]{Unit.DIORITE,Unit.BASALT,Unit.ANDESITE},new double[]{40,35,25});
    private static final Row ON_DIORITE=new Row(new Unit[]{Unit.GRANITE,Unit.DEEPSLATE,Unit.ANDESITE},new double[]{50,30,20});
    private static final Row DARK=new Row(new Unit[]{Unit.GRANITE,Unit.DIORITE,Unit.TUFF},new double[]{50,35,15});
    private static final Row PALE=new Row(new Unit[]{Unit.GRANITE,Unit.DIORITE,Unit.ANDESITE,Unit.DEEPSLATE},new double[]{35,25,20,20});
    private static final Row OTHER=new Row(new Unit[]{Unit.GRANITE,Unit.DIORITE},new double[]{50,50});
    private static Row row(Unit ground) {
        return switch(ground) {
            case GNEISS,ANDESITE,GREYWACKE,TUFF -> GREY;
            case GRANITE -> ON_GRANITE;
            case DIORITE -> ON_DIORITE;
            case BASALT,DOLERITE,DEEPSLATE,BRECCIA -> DARK;
            case LIMESTONE,DOLOMITE,KARST,SANDSTONE,RED_SANDSTONE,MUDSTONE,GYPSUM,ANHYDRITE,HALITE -> PALE;
            default -> OTHER;
        };
    }
    /** The contrast table's unit for a ground rock at a unit-interval draw. */
    static Unit contrast(Unit ground,double u) {
        var r=row(ground);double total=0,acc=0;
        for(double p:r.pct()) total+=p;
        double at=u*total;
        for(int i=0;i<r.to().length;i++) {acc+=r.pct()[i];if(at<acc) return r.to()[i];}
        return r.to()[r.to().length-1];
    }
    /** The ERRATIC and LAG fallback (4.1) as a pure function: a found unit that can stand and looks unlike the ground is the rock; otherwise 15% keep the
     *  local rock (when it can stand) and the rest take the contrast table. */
    Rock choose(Unit ground,Unit found,Origin origin,int source,double keep,double table) {
        boolean usable=found!=null&&(!tuning.rankFilter()||forming(found))&&look(found)!=look(ground);
        if(usable) return new Rock(found,ground,origin,source);
        if(keep<KEEP_LOCAL&&(!tuning.rankFilter()||forming(ground))) return new Rock(ground,ground,Origin.SAME,source);
        return new Rock(contrast(ground,table),ground,Origin.CONTRAST,source);
    }

    // ------------------------------------------------------------------ canonical coordinates and hashes
    /** A site coordinate in the planet's own plane: a WRAPPED far copy of a cell is shifted by the side. */
    private int canon(int v) {return wrapped?Math.floorMod(v+half,side)-half:v;}
    private static double unit(long seed,int slot) {return Noise.unit(seed+slot*K0);}
    private static double at(long seed,int slot,int i,int k) {return Noise.unit(seed+slot*K0+i*K1+k*K2);}

    // ------------------------------------------------------------------ the rock of a site
    private double acc(int cell) {return Glaciation.accumulation(model.temperature(cell),model.moisture(cell),Glaciation.MAXIMUM_COOLING);}
    /** The coarse cell an up-ice walk of the given distance class ends in (cached per cell and class). */
    int provenance(int start,int klass) {
        long key=(long)start*DISTANCE.length+klass;
        var hit=provenance.get(key);
        if(hit!=null) return hit;
        double cw=grid.config.cellWidth(),dist=DISTANCE[klass];
        int k=Math.max(1,(int)Math.ceil(dist/(MAX_STEPS*cw)));
        int steps=Math.clamp(Math.round(dist/(k*cw)),1,MAX_STEPS);
        int cur=start;double a=acc(cur);
        for(int s=0;s<steps;s++) {
            int best=cur;double bestA=a,bestH=model.height(cur);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int n=grid.neighbor(cur,dx*k,dz*k);double an=acc(n),hn=model.height(n);
                boolean upIce=an>bestA+PLATEAU;
                boolean upGround=an>=ICE_SATURATED&&bestA>=ICE_SATURATED&&hn>bestH+1;
                if(upIce||upGround) {best=n;bestA=an;bestH=hn;}
            }
            if(best==cur) break;
            cur=best;a=bestA;
        }
        if(provenance.size()>INFO_CACHE*8) provenance.clear();
        provenance.put(key,cur);
        return cur;
    }
    /** The rock a cell's ice carries: {@link Glaciers#erratic}, at the knob's depth under the cell's height. */
    private Unit carried(int cell) {
        if(tuning.erraticDepth()==14) return Glaciers.erratic(model,cell);
        return model.lithology.profile(cell,grid.face(cell),grid.u(cell),grid.v(cell)).at(model.height(cell)-tuning.erraticDepth());
    }
    /** The coarse cell an ERRATIC site's rock came from (also the end of its drawn arrow in the provenance plan). */
    public int provenanceCell(Site site) {
        int start=grid.cellAt(canon(site.x()),canon(site.z()));
        return provenance(start,distanceClass(site.seed()));
    }
    private static int distanceClass(long siteSeed) {
        double u=unit(siteSeed^SALT,1);
        for(int i=0;i<DISTANCE_CDF.length;i++) if(u<DISTANCE_CDF[i]) return i;
        return DISTANCE.length-1;
    }

    private Info info(Site site) {
        var hit=infos.get(site.key());
        if(hit!=null) return hit;
        var built=build(site);
        if(infos.size()>INFO_CACHE) infos.clear();
        infos.put(site.key(),built);
        return built;
    }
    private Info build(Site site) {
        int x=canon(site.x()),z=canon(site.z());
        var s=model.column(x,z);
        int top=s.top(sea);
        var profile=model.lithology.profile((double)x,(double)z);
        Unit ground=profile.at(top-4);
        long seed=site.seed()^SALT;
        double keep=unit(seed,2),table=unit(seed,3);
        Rock rock;
        if(!tuning.differentRock()) rock=new Rock(ground,ground,Origin.LOCAL,-1);
        else rock=switch(site.kind()) {
            case ERRATIC -> {
                int src=provenanceCell(site);
                yield choose(ground,carried(src),Origin.UP_ICE,src,keep,table);
            }
            case LAG -> {
                Unit found=null;
                for(int h=6;h<=90;h+=6) {
                    Unit u=profile.at(top+h);
                    if(!tuning.rankFilter()||forming(u)) {found=u;break;}
                }
                yield choose(ground,found,Origin.LOST_BED,-1,keep,table);
            }
            case ROCKFALL -> cliffRock(site,ground,table);
            case CORESTONE -> forming(ground)||!tuning.rankFilter()?new Rock(ground,ground,Origin.LOCAL,-1)
                    :new Rock(contrast(ground,table),ground,Origin.CONTRAST,-1);
        };
        var zone=model.ecoregions().at(x,z,s).zone();
        return new Info(rock,zone,s.moisture());
    }
    /** The cliff's own rock, read where the steepest step is; a weak unit there falls back to the nearest strong bed below and then above it. */
    private Rock cliffRock(Site site,Unit ground,double table) {
        var cliff=site.cliff();
        if(cliff==null) return forming(ground)?new Rock(ground,ground,Origin.LOCAL,-1):new Rock(contrast(ground,table),ground,Origin.CONTRAST,-1);
        var p=model.lithology.profile((double)canon((int)Math.floor(cliff.midX())),(double)canon((int)Math.floor(cliff.midZ())));
        double mid=cliff.midHeight();
        Unit u=p.at(mid);
        if(forming(u)||!tuning.rankFilter()) return new Rock(u,ground,Origin.CLIFF,-1);
        for(int d=6;d<=60;d+=6) {
            Unit down=p.at(mid-d);
            if(forming(down)) return new Rock(down,ground,Origin.CLIFF,-1);
            Unit up=p.at(mid+d);
            if(forming(up)) return new Rock(up,ground,Origin.CLIFF,-1);
        }
        return new Rock(contrast(ground,table),ground,Origin.CONTRAST,-1);
    }

    /** The rock of a site: one rock for every body of the site (BOULDERS.md 4.1, "one block per site"). */
    public Rock rock(Site site) {return info(site).rock();}
    /** The zone the site stands in (the forest rule of the moss reads it). */
    public Ecoregions.Zone zone(Site site) {return info(site).zone();}
    /** The column moisture at the site (the grass rule reads it). */
    public double moisture(Site site) {return info(site).moisture();}

    // ------------------------------------------------------------------ second rock (6.2)
    private static final Map<Unit,Pair> PAIRS;
    static {
        var m=new EnumMap<Unit,Pair>(Unit.class);
        m.put(Unit.GRANITE,new Pair(Unit.DOLERITE,SecondForm.DYKE));              // the classic dark dyke
        m.put(Unit.DIORITE,new Pair(Unit.DOLERITE,SecondForm.DYKE));              // same swarm
        m.put(Unit.GNEISS,new Pair(Unit.GRANITE,SecondForm.DYKE));                // a pale granite vein in basement
        m.put(Unit.GREYWACKE,new Pair(Unit.DEEPSLATE,SecondForm.CONTACT));        // a slate bed of a turbidite
        m.put(Unit.DEEPSLATE,new Pair(Unit.GREYWACKE,SecondForm.CONTACT));
        m.put(Unit.ANDESITE,new Pair(Unit.TUFF,SecondForm.CONTACT));              // ash on lava
        m.put(Unit.TUFF,new Pair(Unit.ANDESITE,SecondForm.CONTACT));
        m.put(Unit.BASALT,new Pair(Unit.TUFF,SecondForm.CONTACT));                // ash between flows
        m.put(Unit.DOLERITE,new Pair(Unit.GRANITE,SecondForm.CONTACT));           // a sill against its country rock
        m.put(Unit.BRECCIA,new Pair(Unit.ANDESITE,SecondForm.CONTACT));           // the rock it broke from
        m.put(Unit.SANDSTONE,new Pair(Unit.RED_SANDSTONE,SecondForm.CONTACT));    // red-bed contact
        m.put(Unit.RED_SANDSTONE,new Pair(Unit.SANDSTONE,SecondForm.CONTACT));
        m.put(Unit.LIMESTONE,new Pair(Unit.DOLOMITE,SecondForm.CONTACT));         // a dolomitised bed
        m.put(Unit.DOLOMITE,new Pair(Unit.LIMESTONE,SecondForm.CONTACT));
        m.put(Unit.PERIDOTITE,new Pair(Unit.SERPENTINITE,SecondForm.CONTACT));    // a serpentinised margin
        m.put(Unit.SERPENTINITE,new Pair(Unit.PERIDOTITE,SecondForm.CONTACT));
        PAIRS=Collections.unmodifiableMap(m);
    }
    /** The units that have a second rock: every boulder-forming unit (rank &gt;= 3). */
    public static Set<Unit> paired() {return PAIRS.keySet();}
    /** The second rock of a rock and how they meet, or null for a unit that is never a boulder. */
    public static Pair pairOf(Unit primary) {return PAIRS.get(primary);}

    /** The second-rock decision of one body: picked by hash on W &gt;= 5 (a pair per SITE, so the same rock pairs every body of the site; the plane and its dip are per body), then kept only
     *  if its share of the visible voxels is inside the bar. Every number is read from a fixed slot of the BODY seed: nothing depends on the chunk. */
    SecondRock second(Rock rock,Voxels vox,int width,long bs) {
        var knobs=tuning.second();
        Pair pair=pairOf(rock.unit());
        if(pair==null||width<knobs.minWidth()||unit(bs,60)>=SECOND_PICK*knobs.pickScale()) return SecondRock.NONE;
        if(!knobs.sitePair()) {                                                // the mutant: a pair drawn per body
            var all=new ArrayList<>(PAIRS.values());
            pair=all.get((int)(unit(bs,64)*all.size()));
        }
        var shell=vox.shellCells();
        int n=0;double cx=0,cz=0;
        for(var c:vox.footprint()) {cx+=c[0];cz+=c[1];n++;}
        if(shell.length==0||n==0) return new SecondRock(true,null,SecondForm.NONE,Set.of(),0);
        cx/=n;cz/=n;
        int hv=Math.max(1,vox.visibleHeight());
        double az=unit(bs,62)*Math.PI*2,ca=Math.cos(az),sa=Math.sin(az);
        double nx,ny,nz,d,rx,rz,ry;                                           // a cell is second when n . (p - r) is over 0 (contact) or within d of 0 (dyke)
        boolean dyke=pair.form()==SecondForm.DYKE;
        if(dyke) {
            double dip=Math.toRadians(65+20*unit(bs,61));                      // steep: 65 to 85 degrees
            nx=Math.sin(dip)*ca;ny=Math.cos(dip);nz=Math.sin(dip)*sa;
            double off=(2*unit(bs,63)-1)*.25*width;                            // within .25 W of the centre
            rx=cx+off*ca;ry=hv*.5;rz=cz+off*sa;
            d=.5*(1+unit(bs,65));                                              // half the thickness: the band is 1 to 2 blocks thick
        } else {
            double dip=Math.toRadians(15+25*unit(bs,61));                      // 15 to 40 degrees
            nx=Math.sin(dip)*ca;ny=Math.cos(dip);nz=Math.sin(dip)*sa;
            rx=cx;ry=hv*(.45+.30*unit(bs,63));rz=cz;                           // the plane at .45 to .75 of the visible height
            d=0;
        }
        Set<Long> cells=new HashSet<>();
        for(int i=vox.minI();i<=vox.maxI();i++) for(int k=vox.minK();k<=vox.maxK();k++) {
            int lo=vox.lowest(i,k);
            if(lo==BoulderBody.NONE) continue;
            int hi=vox.highest(i,k);
            for(int j=lo;j<=hi;j++) {
                if(!vox.contains(i,j,k)) continue;
                double side=nx*(i-rx)+ny*(j-ry)+nz*(k-rz);
                if(dyke?Math.abs(side)<=d:side>0) cells.add(BoulderBody.pack(i,j,k));
            }
        }
        if(knobs.loneFlip()) cells=withoutLoneExposed(shell,cells);
        int visible=0;
        for(var c:shell) if(cells.contains(BoulderBody.pack(c[0],c[1],c[2]))) visible++;
        double share=visible/(double)shell.length;
        if(knobs.shareCheck()&&(share<SECOND_SHARE_MIN||share>shareMax(pair.form()))) return new SecondRock(true,null,SecondForm.NONE,Set.of(),share);
        if(cells.isEmpty()) return new SecondRock(true,null,SecondForm.NONE,Set.of(),share);
        if(knobs.componentCheck()&&smallestExposedComponent(shell,cells)<SECOND_MIN_COMPONENT) return new SecondRock(true,null,SecondForm.NONE,Set.of(),share);
        return new SecondRock(true,pair.second(),pair.form(),Set.copyOf(cells),share);
    }

    /** LB-6s2: the second rock without its lone exposed cells: a shell voxel of the second rock with no second-rock shell voxel on any of its six faces is flipped back to the primary rock (a cube
     *  pasted on a face, which a 26-connected component links over a diagonal). The second-rock cells straight below it in its column that are not on the shell go back with it, so a contact stays
     *  up-closed (second rock over second rock in a column). One simultaneous pass over the shell, a pure function of the body: the same set whatever order the chunks come in. */
    public static Set<Long> withoutLoneExposed(int[][] shell,Set<Long> second) {
        var exposed=new HashSet<Long>();
        for(var c:shell) {long k=BoulderBody.pack(c[0],c[1],c[2]);if(second.contains(k)) exposed.add(k);}
        var out=new HashSet<Long>(second);
        int[][] face={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for(var c:shell) {
            long k=BoulderBody.pack(c[0],c[1],c[2]);
            if(!second.contains(k)) continue;
            boolean mate=false;
            for(var f:face) if(exposed.contains(BoulderBody.pack(c[0]+f[0],c[1]+f[1],c[2]+f[2]))) {mate=true;break;}
            if(mate) continue;
            out.remove(k);
            for(int j=c[1]-1;;j--) {                                              // the hidden run below goes back too
                long below=BoulderBody.pack(c[0],j,c[2]);
                if(!second.contains(below)||exposed.contains(below)) break;
                out.remove(below);
            }
        }
        return out;
    }

    /** LB-6r: the size of the smallest exposed component of either rock: the shell voxels of the second rock (in {@code second}) and the shell voxels of the primary (the rest), each split into
     *  26-connected components. A component of 1 to 3 cells is a stray cube on a face (the voxel set is untouched: the body is refused its second rock instead). */
    public static int smallestExposedComponent(int[][] shell,Set<Long> second) {
        var index=new HashMap<Long,Integer>();
        for(int n=0;n<shell.length;n++) index.put(BoulderBody.pack(shell[n][0],shell[n][1],shell[n][2]),n);
        boolean[] seen=new boolean[shell.length];
        int smallest=Integer.MAX_VALUE;
        var stack=new ArrayDeque<Integer>();
        for(int n=0;n<shell.length;n++) {
            if(seen[n]) continue;
            boolean group=second.contains(BoulderBody.pack(shell[n][0],shell[n][1],shell[n][2]));
            int size=0;
            seen[n]=true;stack.push(n);
            while(!stack.isEmpty()) {
                int c=stack.pop();size++;
                for(int di=-1;di<=1;di++) for(int dj=-1;dj<=1;dj++) for(int dk=-1;dk<=1;dk++) {
                    if(di==0&&dj==0&&dk==0) continue;
                    Integer m=index.get(BoulderBody.pack(shell[c][0]+di,shell[c][1]+dj,shell[c][2]+dk));
                    if(m==null||seen[m]) continue;
                    if(second.contains(BoulderBody.pack(shell[m][0],shell[m][1],shell[m][2]))!=group) continue;
                    seen[m]=true;stack.push(m);
                }
            }
            smallest=Math.min(smallest,size);
        }
        return smallest;
    }

    // ------------------------------------------------------------------ ore hosts (4.2)
    /** The ore a body of this rock may hold: IRON, COPPER or null. Which block holds it is {@code HostOreContent.of(ore, rock block)}, the one lookup
     *  (ORES-EVERY-ROCK 4.1); breccia, sandstone, calcite and mod limestone hold none here (BOULDERS.md 6.3, D5). */
    public static Deposits.Ore host(Unit unit) {
        return switch(unit) {
            case BASALT,DOLERITE,PERIDOTITE,SERPENTINITE,GNEISS,GREYWACKE,DEEPSLATE -> Deposits.Ore.IRON;
            case GRANITE,DIORITE,ANDESITE,TUFF,RED_SANDSTONE -> Deposits.Ore.COPPER;
            default -> null;
        };
    }

    // ------------------------------------------------------------------ the body, dressed
    public static BoulderBody.Form formOf(Body body) {
        return BoulderBody.form(BoulderBody.Kind.valueOf(body.kind().name()),body.width(),body.seed());
    }
    public Dressing dress(Site site,Body body) {
        var info=info(site);
        var form=formOf(body);
        return dress(info.rock(),info.zone(),info.moisture(),body.width(),body.seed(),form,Voxels.of(form));
    }
    /** The dressing of one body from its rock, its site's zone and moisture, its width and its seed. */
    Dressing dress(Rock rock,Ecoregions.Zone zone,double moisture,int width,long bodySeed,BoulderBody.Form form,Voxels vox) {
        long bs=bodySeed^SALT^0x0B01DE5L;
        var oreCells=new HashSet<Long>();
        // ----- second rock (6.2): decided first, so the ore can keep out of its cells
        var second=second(rock,vox,width,bs);
        // ----- ore
        int[][] tops=tuning.stepTest()?vox.topCells():exposedTops(vox);
        var topSet=new HashSet<Long>();
        for(var c:tops) topSet.add(BoulderBody.pack(c[0],c[1],c[2]));
        var avoid=new HashSet<Long>(topSet);                                  // cells the ore never takes: the top cells and (LB-6e) the second rock's cells
        if(tuning.second().oreFilter()) avoid.addAll(second.cells());
        boolean oreOnFace=false;int ore=0;
        Deposits.Ore host=host(rock.unit());
        // Blackstone copper was retired. Keep the former exclusions for moss on steep
        // top faces so adjacent new chunks retain the old dressing, but publish no ore.
        boolean maskOnly=rock.unit()==Unit.BRECCIA&&tuning.hostCheck();
        boolean hasOre=width>=ORE_MIN_WIDTH&&(host!=null||maskOnly||!tuning.hostCheck())&&unit(bs,1)<ORE_SHARE*tuning.oreScale();
        if(hasOre) {
            if(host==null&&!maskOnly) host=Deposits.Ore.IRON;                // the mutant (hostCheck off): iron, which the table holds in every rock that has no boulder ore
            var cells=oreCells(vox,width,bs,avoid);
            for(var c:cells) {
                oreCells.add(BoulderBody.pack(c[0],c[1],c[2]));
                if(vox.depth(c[0],c[1],c[2])==0) oreOnFace=true;
            }
            ore=cells.size();
        }
        // ----- moss tops (3.1, 3.2, 6.4)
        boolean forest=zone.forest();
        boolean dry=zone.lattice()&&zone.band==0||zone==Ecoregions.Zone.WARM_DESERT||zone==Ecoregions.Zone.HOT_DESERT||zone==Ecoregions.Zone.BADLANDS;
        boolean carries=forest||!tuning.forestCheck()
                ?unit(bs,3)<MOSS_SHARE*tuning.forestScale()
                :width>=OPEN_MIN_WIDTH&&moisture>=OPEN_MOISTURE&&!dry&&unit(bs,2)<OPEN_SHARE*tuning.openScale();
        Set<Long> mossTops=Set.of();
        if(carries) {
            boolean forestLike=forest||!tuning.forestCheck();
            double lo=forestLike?FOREST_COVER_LOW:OPEN_COVER_LOW,hi=forestLike?FOREST_COVER_HIGH:OPEN_COVER_HIGH;
            mossTops=mossTops(vox,oreCells,bs,lo+(hi-lo)*unit(bs,4),forestLike);
        }
        if(maskOnly) return new Dressing(rock,vox,null,Set.of(),mossTops,!mossTops.isEmpty(),0,false,forest,second);
        return new Dressing(rock,vox,ore>0?host:null,Set.copyOf(oreCells),mossTops,!mossTops.isEmpty(),ore,oreOnFace,forest,second);
    }

    /** The mutant's "top cells": every voxel with air above it, steep or not (what the step test of {@link Voxels#isTopCell} refuses). */
    private static int[][] exposedTops(Voxels vox) {
        var out=new ArrayList<int[]>();
        for(int i=vox.minI();i<=vox.maxI();i++) for(int k=vox.minK();k<=vox.maxK();k++) {
            int j=vox.highest(i,k);
            if(j!=BoulderBody.NONE&&j>=0) out.add(new int[]{i,j,k});
        }
        return out.toArray(new int[0][]);
    }

    // ------------------------------------------------------------------ ore clusters
    /** The ore voxels of a body: 1 + W/5 clusters, in total between {@link #ORE_MIN_SHARE} and {@link #ORE_MAX_SHARE} of its voxels. */
    private List<int[]> oreCells(Voxels vox,int width,long bs,Set<Long> tops) {
        int count=vox.count();
        int lo=(int)Math.ceil(ORE_MIN_SHARE*count),hi=(int)Math.floor(ORE_MAX_SHARE*count);
        if(hi<lo||hi<1) return List.of();
        int total=lo+(int)(unit(bs,11)*(hi-lo+1));
        int clusters=Math.max(1,Math.min(1+width/5,total/CLUSTER_MIN));
        total=Math.min(total,clusters*CLUSTER_MAX);
        var shell=new ArrayList<int[]>();
        for(var c:vox.shellCells()) if(!tops.contains(BoulderBody.pack(c[0],c[1],c[2]))&&!vox.isTopCell(c[0],c[1],c[2])) shell.add(c);
        List<int[]> deep=withDepth(vox,2,tops);
        if(deep.isEmpty()) deep=withDepth(vox,1,tops);
        if(deep.isEmpty()) deep=shell;
        var taken=new LinkedHashSet<Long>();
        var out=new ArrayList<int[]>();
        for(int c=0;c<clusters;c++) {
            int size=total/clusters+(c<total%clusters?1:0);
            boolean onShell=tuning.shellSeeds()&&unit(bs,20+c)<.5;
            var pool=onShell&&!shell.isEmpty()?shell:deep;
            if(pool.isEmpty()) continue;
            int pick=(int)(unit(bs,40+c)*pool.size());
            int[] seed=null;
            for(int n=0;n<pool.size();n++) {
                var cand=pool.get((pick+n)%pool.size());
                if(!taken.contains(BoulderBody.pack(cand[0],cand[1],cand[2]))) {seed=cand;break;}
            }
            if(seed==null) continue;
            var members=new ArrayList<int[]>();
            members.add(seed);taken.add(BoulderBody.pack(seed[0],seed[1],seed[2]));out.add(seed);
            int[][] dirs={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
            // the hashed walk: a random member, a random direction; then, if it boxed itself in, every member's neighbours in turn
            for(int t=0;t<size*12&&members.size()<size;t++) {
                var from=members.get((int)(unit(bs,1000+c*256+t*2)*members.size()));
                var d=dirs[(int)(unit(bs,1001+c*256+t*2)*6)];
                grow(vox,tops,taken,members,out,from[0]+d[0],from[1]+d[1],from[2]+d[2]);
            }
            for(int m=0;m<members.size()&&members.size()<size;m++) {
                var from=members.get(m);
                for(var d:dirs) if(members.size()<size) grow(vox,tops,taken,members,out,from[0]+d[0],from[1]+d[1],from[2]+d[2]);
            }
            // a spire whose neighbours are all top cells: the nearest free candidate cells, so the body still holds its share
            while(members.size()<size) {
                int[] best=null;double bd=Double.MAX_VALUE;
                for(var pool2:List.of(shell,deep)) for(var cand:pool2) {
                    if(taken.contains(BoulderBody.pack(cand[0],cand[1],cand[2]))) continue;
                    double d=Math.pow(cand[0]-seed[0],2)+Math.pow(cand[1]-seed[1],2)+Math.pow(cand[2]-seed[2],2);
                    if(d<bd) {bd=d;best=cand;}
                }
                if(best==null) break;
                members.add(best);taken.add(BoulderBody.pack(best[0],best[1],best[2]));out.add(best);
            }
        }
        return out;
    }
    private static void grow(Voxels vox,Set<Long> tops,Set<Long> taken,List<int[]> members,List<int[]> out,int i,int j,int k) {
        long key=BoulderBody.pack(i,j,k);
        if(j<0||!vox.contains(i,j,k)||taken.contains(key)||tops.contains(key)||vox.isTopCell(i,j,k)) return;
        var cell=new int[]{i,j,k};
        members.add(cell);taken.add(key);out.add(cell);
    }
    private static List<int[]> withDepth(Voxels vox,int depth,Set<Long> tops) {
        var out=new ArrayList<int[]>();
        for(int i=vox.minI();i<=vox.maxI();i++) for(int k=vox.minK();k<=vox.maxK();k++) {
            int lo=vox.lowest(i,k),hi=vox.highest(i,k);
            if(lo==BoulderBody.NONE) continue;
            for(int j=Math.max(0,lo);j<=hi;j++)
                if(vox.contains(i,j,k)&&vox.depth(i,j,k)>=depth&&!tops.contains(BoulderBody.pack(i,j,k))) out.add(new int[]{i,j,k});
        }
        return out;
    }

    // ------------------------------------------------------------------ the moss patch (BOULDERS.md 3.2)
    /** An OUTER LIP: a column with a 4-neighbour that is empty (no rock at j &gt;= 0) or at least 2 lower. Every outline column of a body is one. */
    public static boolean outerLip(Voxels v,int i,int k) {return outerLip(v::highest,i,k);}
    /** The same rule over any top map ({@code tops} gives a column's highest j, or {@link BoulderBody#NONE} or a negative for no rock): the typed fixtures of the tests use it. */
    static boolean outerLip(java.util.function.IntBinaryOperator tops,int i,int k) {
        int t=tops.applyAsInt(i,k);
        if(t==BoulderBody.NONE||t<0) return false;
        for(int[] d:DIRS) {
            int n=tops.applyAsInt(i+d[0],k+d[1]);
            if(n==BoulderBody.NONE||n<0||t-n>=2) return true;
        }
        return false;
    }
    private static final int[][] DIRS={{1,0},{-1,0},{0,1},{0,-1}};

    /** The moss-topped cells of a body: the packed TOP VOXEL of a column (any column of the footprint, outline and step tops included), never an ore cell. One to
     *  three hashed seeds, the first an outer lip on the north half; the patch grows over 4-connected columns whose tops are within 2, the raggedest and
     *  lowest first, to the cover; it never takes more than {@link #LIP_MAX} of the outer lips and tops up to {@link #LIP_MIN}; a component with no outer lip is dropped. */
    Set<Long> mossTops(Voxels vox,Set<Long> oreKeys,long bs,double cover,boolean crownOk) {
        boolean interior=tuning.interiorTopsOnly();
        var cand=new ArrayList<int[]>();
        if(interior) {
            for(var c:vox.topCells()) if(!oreKeys.contains(BoulderBody.pack(c[0],c[1],c[2]))) cand.add(new int[]{c[0],c[1]+1,c[2]});
        } else {
            for(var c:vox.topFaces()) if(!oreKeys.contains(BoulderBody.pack(c[0],c[1]-1,c[2]))) cand.add(c);
        }
        int n=cand.size();
        if(n==0) return Set.of();
        var index=new HashMap<Long,Integer>();
        boolean[] outer=new boolean[n];
        int outerTotal=0;
        double mk=0;
        for(int c=0;c<n;c++) {
            var f=cand.get(c);
            index.put(BoulderBody.pack(f[0],0,f[2]),c);
            outer[c]=outerLip(vox,f[0],f[2]);
            if(outer[c]) outerTotal++;
            mk+=f[2];
        }
        mk/=n;
        // seeds: the first an outer lip on the north (shaded) half, the rest anywhere (a forest body may take the crown)
        int seeds=1+(int)(unit(bs,5)*3);
        int[] sd=new int[seeds];
        var north=new ArrayList<Integer>();var lips=new ArrayList<Integer>();
        for(int c=0;c<n;c++) if(outer[c]) {lips.add(c);if(cand.get(c)[2]<=mk) north.add(c);}
        var firstPool=north.isEmpty()?lips:north;
        if(interior||firstPool.isEmpty()) sd[0]=(int)(unit(bs,300)*n);
        else sd[0]=firstPool.get((int)(unit(bs,300)*firstPool.size()));
        for(int s=1;s<seeds;s++) sd[s]=(int)(unit(bs,300+s)*n);
        double[] phase=new double[seeds],lobe=new double[seeds];
        for(int s=0;s<seeds;s++) {phase[s]=unit(bs,310+s)*Math.PI*2;lobe[s]=.25+.3*unit(bs,320+s);}
        // the depth of each column from the nearest outer lip: the cloth lies over the outline and reaches inward, so an interior blob (all its edge bare rock) scores badly
        int[] depth=new int[n];Arrays.fill(depth,Integer.MAX_VALUE);
        var bfs=new ArrayDeque<Integer>();
        for(int c=0;c<n;c++) if(outer[c]) {depth[c]=0;bfs.add(c);}
        while(!bfs.isEmpty()) {
            int c=bfs.poll();var f=cand.get(c);
            for(int[] d:DIRS) {Integer nb=index.get(BoulderBody.pack(f[0]+d[0],0,f[2]+d[1]));if(nb!=null&&depth[nb]==Integer.MAX_VALUE) {depth[nb]=depth[c]+1;bfs.add(nb);}}
        }
        double[] score=new double[n];
        for(int c=0;c<n;c++) {
            var cell=cand.get(c);
            double best=Double.MAX_VALUE;
            for(int s=0;s<seeds;s++) {
                var o=cand.get(sd[s]);
                double dx=cell[0]-o[0],dz=cell[2]-o[2],dist=Math.hypot(dx,dz),a=Math.atan2(dz,dx);
                double d=dist*(1+lobe[s]*Math.sin(2*a+phase[s])+.5*lobe[s]*Math.sin(3*a-phase[s]));
                d+=HIGHER_COST*Math.max(0,cell[1]-o[1]);   // the cloth runs down from where it was laid, not up the dome
                best=Math.min(best,d);
            }
            if(!interior&&depth[c]!=Integer.MAX_VALUE) best+=LIP_PULL*depth[c];
            score[c]=best*(.75+.5*at(bs,330,cell[0],cell[2]));
        }
        for(int s=0;s<seeds;s++) score[sd[s]]=-1-s;
        int target=Math.clamp(Math.round(cover*n),1,Math.max(1,(int)Math.floor(COVER_MAX*n)));
        int maxLips=Math.max(1,(int)Math.floor(LIP_MAX*outerTotal));
        var picked=new boolean[n];
        int count=0,lipCount=0;
        var frontier=new PriorityQueue<int[]>(Comparator.<int[]>comparingDouble(e->score[e[0]]).thenComparingInt(e->e[0]));
        for(int s=0;s<seeds;s++) frontier.add(new int[]{sd[s]});
        while(!frontier.isEmpty()&&count<target) {
            int c=frontier.poll()[0];
            if(picked[c]) continue;
            if(!interior&&outer[c]&&lipCount>=maxLips) continue;
            picked[c]=true;count++;if(outer[c]) lipCount++;
            var f=cand.get(c);
            for(int[] d:DIRS) {
                Integer nb=index.get(BoulderBody.pack(f[0]+d[0],0,f[2]+d[1]));
                if(nb!=null&&!picked[nb]&&Math.abs(cand.get(nb)[1]-f[1])<=2) frontier.add(new int[]{nb});
            }
        }
        if(!interior) {
            // top up: a patch that kept off the outline (a tall dome) takes the outer lips beside it until it holds LIP_MIN of them
            int need=(int)Math.ceil(LIP_MIN*outerTotal);
            while(lipCount<need) {
                int best=-1;
                for(int c=0;c<n;c++) {
                    if(picked[c]||!outer[c]) continue;
                    var f=cand.get(c);boolean touches=false;
                    for(int[] d:DIRS) {Integer nb=index.get(BoulderBody.pack(f[0]+d[0],0,f[2]+d[1]));if(nb!=null&&picked[nb]&&Math.abs(cand.get(nb)[1]-f[1])<=2) touches=true;}
                    if(touches&&(best<0||score[c]<score[best])) best=c;
                }
                if(best<0) break;
                picked[best]=true;lipCount++;
            }
            // a component of the patch without an outer lip is a lid with a rim round it: it goes
            var comp=new int[n];int id=0;
            for(int c=0;c<n;c++) {
                if(!picked[c]||comp[c]!=0) continue;
                id++;boolean hasLip=false;
                var stack=new ArrayDeque<Integer>();stack.add(c);comp[c]=id;
                var members=new ArrayList<Integer>();
                while(!stack.isEmpty()) {
                    int x=stack.poll();members.add(x);if(outer[x]) hasLip=true;
                    var f=cand.get(x);
                    for(int[] d:DIRS) {Integer nb=index.get(BoulderBody.pack(f[0]+d[0],0,f[2]+d[1]));if(nb!=null&&picked[nb]&&comp[nb]==0) {comp[nb]=id;stack.add(nb);}}
                }
                if(!hasLip) for(int x:members) picked[x]=false;
            }
        }
        var out=new HashSet<Long>();
        for(int c=0;c<n;c++) if(picked[c]) {var f=cand.get(c);out.add(BoulderBody.pack(f[0],f[1]-1,f[2]));}   // cand holds the cell above the top voxel; the moss IS the top voxel
        return Set.copyOf(out);
    }
    /** A cell higher than the seed costs this many blocks of distance per block of height. */
    static final double HIGHER_COST=.6;
    /** A column costs this many blocks of distance per column of depth from the nearest outer lip. */
    static final double LIP_PULL=.5;
}
