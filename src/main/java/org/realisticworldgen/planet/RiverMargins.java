package org.realisticworldgen.planet;

/** R473, R474. WHAT LIVES AT A RIVER'S EDGE, AND WHERE: the reed beds, the lily pads and their flowers, the frogs on the
 *  bank and the spawn they leave in spring -- every one of them placed by what the river is doing there, read from the
 *  river model, and nothing by a noise field over a region.
 *
 *  A river is not the same water all the way along. Its current is fastest down the thalweg, on the outside of a bend
 *  where the flow is thrown against the cut bank, over a riffle where the bed shoals and the water breaks, and on a
 *  steep reach; it is slackest in the shallows on the INSIDE of a bend, over the point bar, in the pools between
 *  riffles, in the backwaters of a reach that splits round islands, and all along a gentle lowland reach. A reed bed is
 *  the mark of the slack water: cattail and bulrush root in the fine silt that settles only where the water is slow, and
 *  a spate tears them out of anywhere it is not. So the rule here is the same three questions a botanist asks at a
 *  river, each a field the model already computes:
 *  <ol>
 *  <li>HOW FAST IS THE REACH ({@link #slack}): the reach's own hydraulic gradient ({@link RiverNetwork#gradient}), which
 *      is what sets a river's speed. The beds are thickest on the flattest reaches and thin to nothing as the river
 *      steepens upstream -- R473's "thins out upstream as the river steepens".</li>
 *  <li>IS THIS WATER SHELTERED ({@link #shelter}): which side of the bend the column is on ({@link RiverNetwork#bendSide},
 *      negative on the inside), and whether the reach splits into low-energy threads round islands
 *      ({@link RiverNetwork#anastomosis}), which is where a river's backwaters are.</li>
 *  <li>IS IT A RIFFLE OR A RAPID ({@link #still}): the pool-riffle rhythm down the reach ({@link RiverNetwork#poolRiffle},
 *      under one over a riffle's crest) and every rapid's window ({@link RiverNetwork#rapidCalm}), which refuse outright,
 *      because R473 says NEVER in fast water or on a riffle, not seldom.</li>
 *  </ol>
 *  Multiplied, never added, so no one clause carries a column (R202); and the climate over them, because a reed bed is
 *  not a plant of frozen water and a water lily is a plant of warm water.
 *
 *  Everything here is PURE -- a model and two integers -- so the census tool measures the same columns the generator
 *  plants. The block half (what the column's real water and ground are) is the generator's, in
 *  {@code RiverMarginDecoration}. Nothing here changes the channel: the margin is laid over a finished river. */
public final class RiverMargins {
    private RiverMargins() {}

    /** The reach that governs a column -- the one the sampler picks, nearest by distance over width -- and the parts of
     *  it the margin reads. {@code t} is the reach's non-jumping parameter (the sampler's own), {@code bend} is positive
     *  toward the outside of a bend and negative toward the inside, scaled by how sharply the reach turns there. */
    public record Reach(int from,double t,double bend,double gradient,double grain,double poolRiffle,double calm,
                        double anastomosis,boolean fall,boolean nearFall) {}

    /** The reach governing the column at a block, or null where no traced channel is near. The same scan, the same
     *  distances and the same winner as {@link PlanetModel}'s sampler, so the margin and the channel agree about which
     *  river a column stands beside. */
    public static Reach reach(PlanetModel m,int blockX,int blockZ) {
        return resolveReach(m,blockX,blockZ);
    }

    /** Pre-decoration owner for same-package geometry regressions. */
    static int governingReach(PlanetModel m,int blockX,int blockZ) {
        var reach=resolveReach(m,blockX,blockZ);
        return reach==null?-1:reach.from();
    }

    private static Reach resolveReach(PlanetModel m,int blockX,int blockZ) {
        var p=m.grid.facePoint(blockX,blockZ);
        int face=p.face();double u=p.u(),v=p.v();
        if(m.config.topology()==PlanetConfig.Topology.CUBE) {
            var c=CubeProjection.canonical(face,u,v);face=c.face();u=c.u();v=c.v();
        } else if(m.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        var grid=m.grid;var rivers=m.rivers;
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        var span=m.channels.legacyCandidates(face,(int)Math.round(gx),(int)Math.round(gz));// RR-1 header: the sampler's own candidate list
        double nearest=Double.POSITIVE_INFINITY;int best=-1;long bestProjection=0;double bestT=0;
        for(int k=span.from();k<span.to();k++) {
            int from=span.cells()[k];
            long projection=rivers.project(from,gx,gz);double t=rivers.fallParameter(from,projection);
            double distance=Math.sqrt(RiverNetwork.distanceSquared(projection))*m.config.cellWidth();
            double width=rivers.channelWidth(from,t,distance),section=rivers.sectionRatio(from,gx,gz);
            boolean migrated=Double.isFinite(section)&&section>=0;
            double widthEff=migrated?rivers.sampledEnvelope(from,t,width):rivers.effectiveWidth(from,width);
            double mouthTip=rivers.mouthTip(from,projection,gx,gz,widthEff);
            widthEff*=mouthTip;
            double ratio=migrated?section/mouthTip:distance/widthEff;
            if(ratio<nearest) {nearest=ratio;best=from;bestProjection=projection;bestT=t;}
        }
        if(best<0) return null;
        boolean fall=rivers.waterfall(best)!=null;
        double t=fall?bestT:rivers.softParameter(best,bestProjection,gx,gz);
        double bend=fall?0:rivers.bendSideAt(best,bestProjection,t);
        return new Reach(best,t,bend,rivers.gradient(best),rivers.grain(best),rivers.poolRiffle(best,t),rivers.rapidCalm(best,t),
                rivers.anastomosis(best),fall,rivers.nearFall(best));
    }

    /** Exposed cut-bank material in the existing river margin. No change to the bed, rim or waterline. */
    public static boolean clayBank(Reach reach,double temperature,double moisture) {
        return reach!=null&&!reach.fall()&&!reach.nearFall()&&reach.bend()>=.08
                &&Sands.chemical(temperature,moisture)>=.55;
    }

    // ---------------------------------------------------------------- the three questions

    /** The hydraulic gradient at and below which a reach is slack water all along its margins, and the one at which its
     *  margins are too fast for anything rooted to hold. Between them the beds thin. A lowland river falls a few parts
     *  in ten thousand; a gravel-bed river in its hills a part or two in a hundred. */
    public static final double SLACK_GRADE=.0025,FAST_GRADE=.018;
    /** How slack a reach's margins are, 1 on a lowland reach to 0 on a steep one: R473's "thins out upstream as the
     *  river steepens". */
    public static double slack(Reach r) {
        return 1-Noise.smooth(Noise.clamp((r.gradient()-SLACK_GRADE)/(FAST_GRADE-SLACK_GRADE),0,1));
    }
    /** How sheltered the water at the column is, 0 to 1: the inside of a bend is sheltered (the point bar builds there
     *  because the water drops what it carries), the outside is the cut bank (the current is thrown against it), and a
     *  straight reach is between. A reach that splits round islands has backwaters behind every one. */
    public static double shelter(Reach r) {
        return Noise.clamp(STRAIGHT-1.9*r.bend()+.9*r.anastomosis(),0,1);
    }
    /** How sheltered a DEAD STRAIGHT reach's margin is, with no bend to take shelter on either side of and no island to
     *  lie behind. It is the ceiling for most of a river, so anything that reads {@link #shelter} or a product of it
     *  against an absolute number has to be scaled against THIS and not against 1. */
    public static final double STRAIGHT=.34;
    /** The pool-riffle depth factor under which a column is on a riffle -- the crest where the thalweg crosses from one
     *  bank to the other and the bed shoals and the water breaks -- and so is refused outright. */
    public static final double RIFFLE=.86;
    /** Whether the water is still enough for anything to root or float in at all: never on a riffle's crest, never in a
     *  rapid's window or the twelve metres before it, never on a fall's reach or in its spray. 0 or a fade to 1. */
    public static double still(Reach r) {
        if(r.fall()||r.nearFall()||r.calm()<1) return 0;
        return Noise.smooth(Noise.clamp((r.poolRiffle()-RIFFLE)/.22,0,1));
    }

    // ---------------------------------------------------------------- the reed bed

    /** The coldest water a reed bed grows in (the model's -1..1 temperature): cattail reaches the boreal forest but not
     *  the tundra, and never the ice of a frozen river ({@link Freezing#MOVING_WATER}). */
    public static final double REED_COLDEST=-.38,REED_FULL=-.12;
    /** The fine bed a reed roots in: 0 for silt and sand, 1 for cobbles ({@link RiverNetwork#grain}); coarse beds hold
     *  fewer, because a reed needs the silt a slack margin lets settle. */
    static double fines(Reach r) {return 1-.75*Noise.smooth(Noise.clamp((r.grain()-.3)/.45,0,1));}
    /** How thick the reed bed is at a column, 0 to 1, from the model alone: slack x sheltered x still x fine x warm
     *  enough. Only columns of a channel's margin carry one ({@link #margin}). */
    public static double reed(PlanetModel m,PlanetModel.Sample s,Reach r) {
        if(r==null||!margin(m,s)) return 0;
        double climate=Noise.smooth(Noise.clamp((s.temperature()-REED_COLDEST)/(REED_FULL-REED_COLDEST),0,1));
        if(climate<=0) return 0;
        return slack(r)*shelter(r)*still(r)*fines(r)*climate;
    }
    /** A channel's margin: inside the band a reed or a pad can stand in, from the shallows well inside the channel out to
     *  the wet foot of the bank, on a river above the sea (a salt marsh is not a reed bed) and not on the water of a lake
     *  or the sea, which the column's own water says. */
    public static boolean margin(PlanetModel m,PlanetModel.Sample s) {
        if(s.channelDistance()<INNER||s.channelDistance()>OUTER) return false;
        int sea=m.config.seaLevel();
        if(s.riverWater()<=sea+1) return false;
        if(Freezing.freezesMovingWater(s.temperature())) return false;
        // A column whose water stands at another level than its river's is a lake's or the sea's.
        return !Double.isFinite(s.water())||Math.abs(s.water()-s.riverWater())<.5;
    }
    /** {@link #margin(PlanetModel,PlanetModel.Sample)} for callers that already hold the column coordinates. */
    public static boolean margin(PlanetModel m,PlanetModel.Sample s,int x,int z) {
        return margin(m,s);
    }
    /** The margin band, in half-widths from the centreline: from the shallows over the inside of the channel's own section
     *  to the foot of the bank just outside it. */
    public static final double INNER=.5,OUTER=1.45;
    /** How much water stands over a margin column's bed, in blocks, as the GENERATOR builds it: 0 at the waterline and
     *  on the rim a block above it, and -1 where the column is no part of this river's own water.
     *
     *  The bed is {@link PlanetModel.Sample#top(int)} -- the channel's exact rebuilt bed inside two and a half
     *  half-widths, which every margin column is within -- and never a raw {@code floor(height)}, which is a block under
     *  the real ground wherever the height's fraction is a half or more. The rim counts as a waterline because the
     *  channel's edge is built a block above its water plane, so that is what most of a river's waterline IS, and a reed
     *  bed's foot is the wet ground at the edge as much as the shallows inside it.
     *
     *  Shared by the rule, the decoration's own reading off the real blocks, the smoke's site picker and the census, so
     *  all four agree about how deep a margin is. */
    public static int marginDepth(PlanetModel m,PlanetModel.Sample s) {
        int sea=m.config.seaLevel(),bed=s.top(sea);
        int surface=(int)Math.floor(Double.isFinite(s.water())?s.water():s.riverWater());
        int over=surface-bed;
        // One or more: that much water stands on the bed. Nought: the bed's top block is at the water's own surface.
        // MINUS ONE is the wet rim -- the channel's edge is built a block above its water plane, which is what most of a
        // river's waterline is -- and counts as a waterline too, because a reed bed's foot is the wet ground at the edge
        // as much as the shallows inside it. Lower than that is dry bank, no part of this river's water, and carries
        // nothing: the same test the decoration makes on the real blocks (top within one of floor(riverWater)).
        return over>=1?over:over>=-1?0:-1;
    }
    /** The reed a column carries: 0 for none, or its height in blocks (2 or 3), before the blocks say what the water
     *  actually is. Clonal: a bed grows in stands from one rhizome, so the thickness is read through a field of stands
     *  about seven blocks across, and the tall and the short plants come in patches of their own. */
    public static int reedAt(PlanetModel m,int x,int z) {
        var s=m.column(x,z);
        if(!margin(m,s,x,z)) return 0;
        var r=reach(m,x,z);
        double density=reed(m,s,r);
        return reedFromDensity(m.seed,x,z,density);
    }
    /** The reed a column carries at a known density (see {@link #reedAt}). */
    public static int reedFromDensity(long seed,int x,int z,double density) {
        if(density<=0) return 0;
        double stand=.5+.5*SubBiomes.patch(seed,x,z,0xB0B5L,7);
        // A STAND IS A WALL, not a scatter. A reed bed grows clonally from one rhizome, so inside a stand nearly every
        // column that can hold a plant holds one and the bed reads as a wall of reed from the bank; between the stands
        // there is open water with a stem here and there. Drawn as a scatter first, the census plan showed a dotted line
        // along the waterline -- salt and pepper, which is noise, and not what a reed bed looks like from a boat.
        double chance=Math.min(1,density*(stand>.42?2.8:.1));
        if(SubBiomes.roll(seed,x,z,0xB0B6L)>=chance) return 0;
        return SubBiomes.patch(seed,x,z,0xB0B7L,4)>-.1?3:2;
    }

    // ---------------------------------------------------------------- the lily pads and their flowers

    /** The coldest and the warm water for a lily pad: the pond lily is a temperate plant and most at home in warm water. */
    public static final double LILY_COLDEST=-.26,LILY_FULL=.08;
    /** The water a pad's rootstock reaches, in blocks: a pad lies OUTSIDE the reed fringe, in water the reeds cannot
     *  stand up out of, and no deeper than a lily's stalk reaches. The reed's own limit is its height: a bulrush is a
     *  block taller than its water and three blocks at most. */
    public static final int PAD_SHALLOW=2,PAD_DEEP=4,REED_DEEP=2;
    /** How thick the lily pads are at a column of a margin, 0 to 1. A lily is rooted in the bed and floats its leaves on
     *  a long stalk, so it wants water that is not only slack but STILL -- the slack factor is squared -- and sheltered,
     *  and warm; it lies a little further out than the reed, in water {@link #PAD_SHALLOW} to {@link #PAD_DEEP} deep. */
    public static double lily(PlanetModel m,PlanetModel.Sample s,Reach r) {
        if(r==null||!margin(m,s)) return 0;
        double warm=Noise.smooth(Noise.clamp((s.temperature()-LILY_COLDEST)/(LILY_FULL-LILY_COLDEST),0,1));
        if(warm<=0) return 0;
        double slack=slack(r);
        return slack*slack*shelter(r)*still(r)*warm;
    }
    /** Whether a column of a margin carries a pad, from its density: pads grow in rafts from one rootstock, so the
     *  density is read through a field of rafts. */
    public static boolean lilyFromDensity(long seed,int x,int z,double density) {
        if(density<=0) return false;
        double raft=.5+.5*SubBiomes.patch(seed,x,z,0x11E9ADL,5);
        return SubBiomes.roll(seed,x,z,0x11E9AEL)<Math.min(1,density*(raft>.5?2.4:.12));
    }
    /** R474. The share of a column's pads that carry a flower: a few among many (about one in eleven in cool water, one
     *  in six in warm), more where the water is warmer, because a water lily flowers more freely the warmer its water. */
    public static double flowering(double temperature) {
        return .09+.08*Noise.smooth(Noise.clamp((temperature-LILY_FULL)/.45,0,1));
    }
    /** Whether a pad at a column is one of the flowering ones. */
    public static boolean flowers(long seed,int x,int z,double temperature) {
        return SubBiomes.roll(seed,x,z,0xF10E4L)<flowering(temperature);
    }
    /** Whether a flowering pad's flower is pink rather than white: the white pond lily of cool water, and more of the pink
     *  and rose ones in warm. */
    public static boolean pink(long seed,int x,int z,double temperature) {
        return SubBiomes.roll(seed,x,z,0x9111CL)<.22+.3*Noise.smooth(Noise.clamp((temperature-.05)/.5,0,1));
    }
    /** The least of {@link Year#summer} at which the water lilies are open: .20 puts the open window from day 4 to day 20
     *  of the 32-day year, half of it, where .35 left them shut 59 % of the year and for the first 5.5 days of a world. */
    public static final float BLOOM_FROM=.20F;
    /** R474. How open the water lilies are at a phase of the year: shut from autumn through the spring, open from day 4
     *  to day 20, as a water lily flowers. This is the phase of the north; see {@link #bloomAt}. */
    public static boolean bloomSeason(float phase) {return Year.summer(phase)>=BLOOM_FROM;}
    /** Whether the lilies are open at a SEASON tick (SN-6b: the calendar's, never the day clock) where the latitude is: the season is local, so south of the equator
     *  the year is turned half round, as the canopy and the wind turn it (negative latitude is south). */
    public static boolean bloomAt(long seasonTick,double latitude) {
        float phase=Year.phase(seasonTick);
        return bloomSeason(latitude<0?(phase+.5F)%1F:phase);
    }

    /** R380. The duckweed that films the most sheltered warm margins, in the water the reeds and the pads leave open: a
     *  floating plant with no root at all, so it gathers where nothing moves it on -- the slack inside of a bend, a
     *  backwater -- and never on a reach with any pace in it. Its own patch field, as it had before the margins were
     *  built, because a mat of duckweed is a drift and not a stand. */
    public static boolean duckweed(long seed,PlanetModel.Sample s,Reach r,int x,int z) {
        if(r==null||s.temperature()<=-.1||shelter(r)<=.45||slack(r)<=.5||still(r)<=0) return false;
        return SubBiomes.patch(seed,x,z,0xD0C3L,5)>.5&&SubBiomes.roll(seed,x,z,0xD0C4L)<.4;
    }

    // ---------------------------------------------------------------- frogs and their spawn

    /** The climate a frog lives in: from the edge of the boreal forest to the tropics, never where the river freezes. */
    public static final double FROG_COLDEST=-.36;
    /** The frog variants' climates, on the model's temperature: the cold frog of the north, the warm frog of the tropics,
     *  and the temperate one between. */
    public static final double COLD_FROG=-.14,WARM_FROG=.42;
    public enum FrogClimate {COLD,TEMPERATE,WARM}
    /** The frog a climate gives. */
    public static FrogClimate frogClimate(double temperature) {
        return temperature<COLD_FROG?FrogClimate.COLD:temperature>WARM_FROG?FrogClimate.WARM:FrogClimate.TEMPERATE;
    }
    /** How good a column of a margin is for frogs, 0 to 1: the slack, sheltered water a frog hunts from and spawns in,
     *  where the climate lets one live. The same water a reed bed grows in, because it is the reeds a frog sits in. */
    public static double frogWater(PlanetModel m,PlanetModel.Sample s,Reach r) {
        if(r==null||!margin(m,s)||s.temperature()<FROG_COLDEST) return 0;
        return slack(r)*shelter(r)*still(r);
    }
    /** The share of chunks of good frog water that hold a frog when they are made: rare, a frog or two now and then along a
     *  slow river, and not a chorus on every bend. */
    public static final double FROG_CHUNK=.07;
    /** R473. Frogspawn in spring, rare: the share of the spring near a player that one clutch is laid in the best water
     *  within reach. Read by the runtime layer; the season's weight multiplies it. */
    public static final double SPAWN_CHANCE=.3;
    /** The least {@link #frogWater} a clutch is laid on, and the water the census counts as a frog's.
     *
     *  IT IS SCALED AGAINST {@link #STRAIGHT}, not against 1. frogWater is slack x shelter x still, and shelter on a
     *  straight reach is .34, so a straight, wholly slack, wholly still margin -- which is as good as most of a lowland
     *  river ever gets, and is exactly the water R473 asks for -- scores .34 and no more. The floor was an absolute .5,
     *  which only a pronounced inside bend can clear: in the first real generated world the best of 5219 margin columns
     *  in the square was .34, so not one clutch could be laid anywhere in it, in spring, at the season's height.
     *
     *  The floor is what makes the water STILL AND SHELTERED. What makes the spawn RARE is the season it is laid in, the
     *  chance at each look, and one clutch at a time in the water round a player -- a rate, not a cut in the map. */
    public static final double SPAWN_WATER=.25;
    /** How far into the spawning season the year is, 0 to 1: frogs spawn in early spring, as soon as the water is open. */
    public static float spawningSeason(float phase) {return Year.weight(phase,Year.SPRING-.04);}
}
