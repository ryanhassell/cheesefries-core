package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/** R198-R201: the underground rivers of karst country, and the passages they cut.
 *
 *  WHAT A RIVER CAVE IS. Waitomo, and every river cave like it, is the same three things in the same order. Water
 *  that fell on insoluble ground runs off it as a stream, meets the limestone and SINKS -- down a shaft or into a
 *  hollow at the contact. It then follows the rock's own plumbing under the hill, downhill all the way, cutting
 *  a meandering passage as it goes, until it RESURGES from a mouth in the side of the valley the trunk river
 *  runs in, at that river's level, because the trunk river is the base level every cave stream in the valley
 *  is graded to. So this class builds each cave river from its mouth upward, exactly the way the geology has to
 *  be read: the resurgence is pinned to a surface river the model already routed, the passage walks up into
 *  the karst away from it, and it ends where the limestone ends or the ground dips, at a sink.
 *
 *  NOT EVERY RIVER GRADES TO ITS VALLEY (R243). About a third of the rivers the walk finds end in a sump at the water table
 *  under the valley side, and where the platform is karstified, high and inland a river is DEEP: its water table lies below
 *  the sea-level datum, so it falls from its sink through its own passage, by rimstone, cascades and falls, to a sump down
 *  there instead ({@link #DEEP_RELIEF}). Both are the same river with its downstream end taken away save a flooded tube.
 *
 *  WHY THE WATER CAN BE TRUSTED. The water level is a step function of arc length that never falls going
 *  upstream, fixed once per river from the terrain along the whole path, and every block decision is a pure
 *  function of the block's position through that one river. Nothing is decided per chunk and nothing depends
 *  on the order chunks are generated in, so a passage cannot disagree with itself across a chunk or region
 *  seam: the level a column reads is the level the river has at that arc length, whichever chunk asks.
 *
 *  WHY IT CANNOT MEET ANOTHER RIVER. Each river is confined to the Voronoi region of its own resurgence, less a
 *  clearance larger than twice the widest envelope. Ownership is decided from resurgence POINTS alone (and what each point's
 *  own bank holds: its limestone and how far up it the first hillside is), which
 *  are cheap and need no other river's path, so two rivers can never overlap and neither needs to know the
 *  other exists. The alternative -- truncating a river where it meets a higher-priority one -- makes every
 *  river depend on its neighbours' final geometry and chains across the planet.
 *
 *  WHY NOT A TUBE. An earlier carver in this project swept a constant radius along a curve and printed a smooth
 *  cylinder through every hillside (R168; ChannelCarve exists because of it). The section here is a
 *  superellipse whose exponents move between a tall narrow canyon and a round phreatic tube along the river,
 *  whose half-width differs on each bank, whose ceiling and walls are frayed by block-scale 3D noise, and
 *  whose water width, headroom and depth all wander with arc length. Turning is limited so the radius of
 *  curvature always exceeds twice the envelope, which is what keeps the nearest-point projection single-valued
 *  inside the passage: a bend tighter than that makes the inside wall of a bend an argmin flip.
 *
 *  TOPOLOGY. Geometry lives in face-local block coordinates and every river stays {@link #MARGIN} blocks clear
 *  of a face edge, a wrap seam and the planet's border. A block anywhere -- including the unfolded ground
 *  outside a cube's net -- is folded onto its canonical face before it is looked up, and since no river comes
 *  within its envelope of any fold line, the lookup is continuous across every seam on every topology. The
 *  cost is a strip beside each seam with no cave rivers in it, recorded rather than hidden.
 *
 *  Pure Java: the block rule is {@link Column#at}, and the generator only maps its codes to block states, so
 *  offline probes read exactly the rule the game does. */
public final class CaveRivers {
    /** What the carve does to one block. KEEP leaves it; SEAL makes it rock if it is air or any fluid, which is
     *  what holds water in; WALL removes any fluid but leaves air, so a dry side passage stays open while an
     *  aquifer pool beside the passage cannot spill into it; RIM is a rimstone crest. */
    public enum Block {KEEP,WALL,SEAL,GRAVEL,CLAY,RIM,AIR,WATER,FALLING}
    /** Face-local tile a set of rivers is built and indexed in, and the bin a segment is registered in. */
    static final int TILE=1024,BIN=32;
    /** Blocks between vertices. Short enough that a bend can be resolved at a stream's width. */
    static final double STEP=6;
    /** Arc length bounds. Real river caves of this kind run a few hundred metres to a couple of kilometres. R251 raised the
     *  longest a walk aims for from 900 and flattened the draw toward it (exponent 1.6 to 1.25): a third of the walks on
     *  LARGE ran their whole target, so the target was the length. */
    static final double MIN_LENGTH=60,MAX_LENGTH=1400;
    /** Clearance from a face edge, a wrap seam or the border: the widest envelope plus the V of an open cut. */
    static final int MARGIN=160;
    /** Blocks of surface river between resurgence candidates, and the least distance between two kept ones. */
    static final double SPACING=380,SEPARATION=200;
    /** Bands of distance to a candidate's hillside, in blocks, for the separation: within one band the hash decides. */
    static final double COVER_BIN=60;
    /** Voronoi clearance between neighbouring rivers. More than twice {@link #REACH}. */
    static final double CLEAR=72;
    /** The widest a column can be from a centreline or an opening and still be touched by the carve. */
    static final double REACH=32;
    /** Rock kept over a passage, and the least below which a roof is removed rather than left as a slab. */
    static final int ROOF=5,THIN=3;
    /** Arc length of rimstone crest on the downstream side of a step, in blocks. Two adjacent columns can differ
     *  in projected arc length by up to two blocks on the inside of the tightest permitted bend, so a crest
     *  thinner than that could be stepped over diagonally and a pool would drain through the gap. */
    static final double RIM=3;
    /** Containment ring around a passage and a pool, in blocks. */
    static final double RING=2.5;
    /** Hard caps on half-widths so the envelope stays under {@link #REACH}. */
    static final double MAX_HALF=11,MAX_SIDE=15;
    /** Arc length below a step over which the roof stays at the upper pool's height. */
    static final double CHAMBER=9;
    /** Refined from play: "maybe we have 20% with big parts (not the whole thing) and then the rest how they are now".
     *
     *  The widest a river without wide sections may be, as a full water width before the along-course wander. The
     *  Pareto tail this caps used to run a few rivers wide from end to end -- 7.5% of LARGE's rivers had water five
     *  blocks wide somewhere, and those were wide over half their length on average -- which is exactly the
     *  whole-river width the refinement rules out. Capped here, the wander keeps such a river under five blocks. */
    static final double NARROW_MAX=3.8;
    /** The share of walked rivers picked for wide sections. Set above one in five because a river too short to hold a
     *  section away from both of its ends, or one whose sections fall in a stretch a sump cuts away, ends up narrow. At .34,
     *  once R251 made rivers longer, 28% of LARGE's rivers had a wide section; .25 holds it near one in five. */
    static final double WIDENED=.25;
    /** The share of rivers PICKED to end in a sump instead of resurging, before the additional attempts at the coast. Most short
     *  rivers have no stretch where a whole flood fits under dry rock, and those resurge whatever they were picked for,
     *  so this lands near one river in three on LARGE. */
    static final double SUMPS=.5;
    /** Arc length of the flooded tube below a sump, and how steeply it dives, in blocks per block of arc. */
    static final double TUBE=24,DIVE=.55;
    /** Coastal karst prefers a sump. Where the covered reach cannot hold one, keep the
     *  ordinary resurgence as a spring. A coastal spring can feed an anchialine system. */
    static final double COAST=320;
    /** Sample the same rings as AnchialineCaves. Coarse terrain can stand above a cut
     *  shoreline, so allow a coastal cell well above the fine sampler's waterline. */
    static final double SEA_STEP=24,SEA_COARSE=24;
    /** R243: how far down from each column's ground a shaft's lip flares, and how fast. Soil depth, so what slumps is soil. */
    static final double SOIL=3,FLARE=.85;
    /** R243: how steeply the walls of an open cut lean back, in blocks outward per block up. At .9 the mouth of a resurgence was
     *  a trench twenty blocks across at the ground, walled in bare rock. */
    static final double LEAN=.5;
    /** R243: the headroom of a resurgence's passage before it goes under a full roof, a low arch a player can still wade. */
    static final double MOUTH=3;
    /** R243, reported from play: "subterranean rivers tend to spawn and then ground out at sea level ... i think they should be
     *  able to go deeper, not be forced to be at water level (like maybe 30% of the time? i still love the current behavior)".
     *
     *  A DEEP river is one whose water table lies below the valley it was walked from, so it does not grade to that river at
     *  all: it falls from its sink through its own passage, by rimstone, cascades and falls, to a sump below the sea-level
     *  datum, and floods on from there out of reach. What makes a river deep is the rock and the ground, not a roll. The
     *  platform must be KARSTIFIED over most of the walk (Lithology's karst column, the platform already dissolved through,
     *  whose plumbing runs deep), the ground over it must stand at least {@link #DEEP_RELIEF} blocks above the sea so there
     *  is a thickness of rock above the water table to fall through, and the sea must be more than {@link #DEEP_COAST}
     *  blocks off, since at a coast the water table is held at sea level. The rest are built exactly as before. */
    static final double DEEP_RELIEF=34,DEEP_COAST=640;
    /** How far under the datum a deep river's base level lies: {@code DEEP_BASE} plus this much per block of relief over
     *  {@link #DEEP_RELIEF}, plus up to {@code DEEP_SPREAD} per river, never over {@code DEEP_MAX}. */
    static final double DEEP_BASE=6,DEEP_PER_RELIEF=.45,DEEP_SPREAD=14,DEEP_MAX=48;
    /** A deep river needs this much passage above its sump to climb to its sink in, and a shaft from its head pool to the
     *  ground no taller than this: where its steps cannot climb that far, its base level is raised until they can, and a
     *  river whose base level then comes within three blocks of the datum is built as an ordinary one. */
    /** Deep head shafts up to sixty blocks are retained as real collapse-pit candidates; only still taller shafts
     *  regrade the river upward. RiverCaveFeatures performs the final dry-mouth, host and connected-volume checks. */
    static final double DEEP_CLIMB=120,DEEP_SHAFT=60;
    /** Tributaries are real pieces of the routed drainage tree. The strongest direct contributor continues as the
     *  trunk; at most this many other contributors become passages, which bounds both tile construction and queries. */
    static final int MAX_BRANCHES=2;
    static final double BRANCH_MIN=60,BRANCH_MAX=420;
    /** Bounded physical fork discovery and geometry attempts. Accepted branches remain capped separately. */
    static final int BRANCH_FORK_STEPS=32,BRANCH_ATTEMPTS=12;
    static final double BRANCH_PLAN_STEP=18;
    static final int BRANCH_PLAN_NODES=1536;
    private static final double[][] RECHARGE_OFFSETS={{0,0},{-.3,0},{.3,0},{0,-.3},{0,.3},
            {-.3,-.3},{-.3,.3},{.3,-.3},{.3,.3}};
    /** Flat tributary pool from the trunk through the entire maximum indexed confluence envelope. */
    static final double BRANCH_FLAT=REACH+CHAMBER+RING;
    /** An indexed course can lie this many owner tiles from the column reading it: the full trunk plus one branch. */
    static final int INDEX_TILES=(int)Math.ceil((MAX_LENGTH+BRANCH_MAX+REACH)/TILE);
    /** Packed geometry references. Trunk segments retain their old non-negative representation. */
    private static final int REF_KIND=0xC0000000,REF_BRANCH=0x80000000,REF_OPENING=0xC0000000;
    private static final int REF_PATH_SHIFT=20,REF_SEGMENT_MASK=(1<<REF_PATH_SHIFT)-1,REF_PATH_MASK=0x3FF;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int side,sea;
    private final int tiles;
    /** Futures, never values computed under a map lock: a computation here forks and joins other tiles' futures, and a
     *  {@code computeIfAbsent} bin held across that deadlocked a third world creation (CLOUD-LIVE C.5). The pattern of
     *  {@code FineErosion.tile}: claim with {@code putIfAbsent}, compute outside every lock, complete the future. */
    private final Map<Long,CompletableFuture<List<Candidate>>> raw=new ConcurrentHashMap<>();
    private final Map<Long,CompletableFuture<Tile>> built=new ConcurrentHashMap<>();
    /** Why a walked candidate was thrown away, for the reports only: 0 no dry bank out of the surface river, 1 a
     *  resurgence at the datum, 2 a walk too short to be a river, 3 a mouth that never went under cover,
     *  4 a river standing above the water table. These diagnostics do not drive generation. */
    private final int[] rejected=new int[5];
    private int coastalSprings;
    private static final int BG_RIVERS=0,BG_FEEDS=1,BG_ATTEMPTS=2,BG_NO_FEED=3,BG_NO_SLOT=4,BG_LOW_FLOW=5,
            BG_NO_JUNCTION=6,BG_NO_RECHARGE=7,BG_WALK=8,BG_LINEAGE=9,BG_ROOF=10,BG_DRY_HEAD=11,
            BG_HOST=12,BG_TABLE=13,BG_ACCEPTED=14,BG_WALK_EDGE=15,BG_WALK_HOST=16,BG_WALK_OWNERSHIP=17,
            BG_WALK_SURFACE=18,BG_WALK_BANKS=19,BG_WALK_TRUNK=20,BG_WALK_BRANCH=21,BG_WALK_TARGET=22,BG_NO_PATH=23;
    private final LongAdder[] branchGates=java.util.stream.IntStream.range(0,24).mapToObj(i->new LongAdder()).toArray(LongAdder[]::new);
    private int walked;
    /** Candidates BEFORE the walk: how many points on a surface river were looked at, how many were in carbonate
     *  country, and how many of those were dropped for having no hillside up the bank within 300 m to come out of.
     *  The walk's own funnel above only ever sees what survives this one, and on a small planet that is where most of
     *  the supply goes. */
    private int seen,inKarst,noHillside;
    /** What the walk made of its candidates, for {@code AnchialineCaves}'s report and for the dark-water census: the
     *  count that survived is {@code all().size()}. */
    public String census() {
        return String.format(java.util.Locale.ROOT,"%d candidates walked; rejected: %d with no dry bank out of the "
                        +"surface river, %d resurging at the datum, %d too short to be a river, %d whose mouth never "
                        +"went under cover, %d STANDING OVER THE WATER TABLE; %d coastal springs retained",
                walked,rejected[0],rejected[1],rejected[2],rejected[3],rejected[4],coastalSprings)
                +String.format(java.util.Locale.ROOT,"; before the walk: %d river cells seen, %d in carbonate country, "
                        +"%d points dropped for no hillside within 300 m up the bank",seen,inKarst,noHillside);
    }
    /** Cheap cumulative diagnostics for branch discovery in the tiles this instance has actually built. */
    public record BranchReport(long rivers,long feeds,long attempts,long noFeed,long noSlot,long lowFlow,
                               long noJunction,long noRecharge,long walk,long lineage,long roof,long dryHead,
                               long host,long table,long accepted,long walkEdge,long walkHost,long walkOwnership,
                               long walkSurface,long walkBanks,long walkTrunk,long walkBranch,long walkTarget,long noPath) {}
    public BranchReport branchReport() {
        long[] n=Arrays.stream(branchGates).mapToLong(LongAdder::sum).toArray();
        return new BranchReport(n[BG_RIVERS],n[BG_FEEDS],n[BG_ATTEMPTS],n[BG_NO_FEED],n[BG_NO_SLOT],n[BG_LOW_FLOW],
                n[BG_NO_JUNCTION],n[BG_NO_RECHARGE],n[BG_WALK],n[BG_LINEAGE],n[BG_ROOF],n[BG_DRY_HEAD],
                n[BG_HOST],n[BG_TABLE],n[BG_ACCEPTED],n[BG_WALK_EDGE],n[BG_WALK_HOST],n[BG_WALK_OWNERSHIP],
                n[BG_WALK_SURFACE],n[BG_WALK_BANKS],n[BG_WALK_TRUNK],n[BG_WALK_BRANCH],n[BG_WALK_TARGET],n[BG_NO_PATH]);
    }
    /** pkg/rock. THE WATER TABLE A RIVER IS CHECKED AGAINST, built once with the rivers and not by the threads that walk them. */
    private final WaterTable table;
    /** pkg/rock. THE RIVER MUST BE AT THE TABLE WHERE IT LEAVES THE ROCK. A cave river is graded to the surface river it resurges into and runs
     *  inland at about that level, so its downstream reach can only be where the aquifer is at that level: a resurgence is an outflow, and
     *  an aquifer that stands tens of blocks UNDER the river (the surface river is losing water there) has nothing to deliver. With the
     *  platform raised (pkg/rock) there were rivers on hillsides whose valleys hang over a deep table, walked as they always were, flat at the
     *  valley's grade over water that is not there: 8.7 percent of the vertices of thirteen SMALL planets stood more than 5 blocks over the table,
     *  71 blocks at the worst, against 3.9 percent and 17 before.
     *
     *  The rule, stated as a rule: UPSTREAM of its phreatic reach a cave river is a vadose stream, falling from the swallet it began at, and
     *  stands over the table by exactly as much as it has climbed: that is not a defect and the long rivers, which climb furthest, must not pay
     *  for it (the first form of this rule judged the whole river and removed 67 of LARGE 847's 2,137 rivers, median length 450, and took the
     *  median from 192 to 187). So only the first {@link #TABLE_REACH} blocks from the downstream end are judged, the reach that is on the
     *  aquifer: a river is not built where, along that reach, it stands more than {@link #TABLE_OVER} blocks over the table (perched ground
     *  excepted, where the comparison is with the perched head) at more than {@link #TABLE_SHARE} of its vertices, or more than {@link #TABLE_MAX}
     *  over the regional table anywhere in it. Counted as rejection 5 in {@link #census}. */
    static final double TABLE_OVER=5,TABLE_SHARE=.25,TABLE_MAX=25,TABLE_REACH=250;
    private boolean standsOverTheTable(int face,double[] x,double[] z,double[] arc,int[] level,int n) {
        int over=0,judged=0;double worst=Double.NEGATIVE_INFINITY;
        for(int i=0;i<n&&arc[i]<=TABLE_REACH;i++) {
            double[] w=world(face,x[i],z[i]);judged++;
            double head=table.headAt(w[0],w[1]);
            double effective=head;
            int cell=grid.cellAt(w[0],w[1]);
            if(table.is(cell,WaterTable.PERCHED)) effective=Math.max(head,table.perchedHead(cell));
            worst=Math.max(worst,level[i]-effective);
            if(level[i]-effective>TABLE_OVER) over++;
        }
        return worst>TABLE_MAX||over>TABLE_SHARE*judged;
    }
    CaveRivers(PlanetModel model) {
        this.model=model;grid=model.grid;seed=model.seed;side=model.config.side();sea=model.config.seaLevel();
        table=WaterTable.of(model);
        tiles=Math.max(1,(side+TILE-1)/TILE);
    }

    // ---- The river record ----
    /** One resurgence, before any walking: a point on a surface river's centreline, the river's tangent, and
     *  which bank the cave comes in from. Everything about ownership is decided from these alone. */
    record Candidate(int face,int from,int index,double x,double z,double tx,double tz,int bank,long hash,int cover) {
        /** Whether this candidate takes the ground from another within {@link #SEPARATION}: the nearer hillside first, in
         *  {@link #COVER_BIN}-block bands, then the lower hash. */
        boolean outranks(Candidate o) {return cover!=o.cover?cover<o.cover:hash<o.hash;}
    }
    /** A daylight opening: the sink shaft at the head, or a collapse over the river. */
    public record Opening(int kind,double s,double x,double z,double radius,int level,double surface) {
        public static final int HEAD=0,CENOTE=1;
    }
    /** Immutable internal view of geometry arrays. It is never exposed by the public River/Branch surface. */
    private static final class Course {
        final double[] x,z,s;final int[] level;final float[] half,left,right,room,depth,style;
        final double covered,sump,ledgeStart,backwaterFrom,backwaterTo;final Opening[] openings;final long hash;
        final int ledgeSide;final boolean[] ledge,ledgeLevel;
        Course(double[] x,double[] z,double[] s,int[] level,float[] half,float[] left,float[] right,float[] room,
               float[] depth,float[] style,double covered,double sump,double ledgeStart,Opening[] openings,long hash) {
            this.x=x;this.z=z;this.s=s;this.level=level;this.half=half;this.left=left;this.right=right;this.room=room;
            this.depth=depth;this.style=style;this.covered=covered;this.sump=sump;this.ledgeStart=ledgeStart;this.openings=openings;this.hash=hash;
            ledgeLevel=new boolean[s.length];int low=0,high=0;
            for(int i=0;i<s.length;i++) {
                while(low<i&&s[i]-s[low]>CHAMBER+8) low++;
                high=Math.max(high,i);while(high+1<s.length&&s[high+1]-s[i]<=CHAMBER+8) high++;
                ledgeLevel[i]=level[low]==level[i]&&level[high]==level[i];
            }
            double leftScore=ledgeScore(-1),rightScore=ledgeScore(1);
            ledgeSide=leftScore==rightScore?((Noise.mix(hash^0x4C4544474542414EL)&1)==0?-1:1):leftScore>rightScore?-1:1;
            boolean[] candidate=new boolean[s.length];for(int i=0;i<s.length;i++) candidate[i]=ledgeVertex(i,ledgeSide);
            ledge=new boolean[s.length];
            for(int from=0;from<s.length;) {
                while(from<s.length&&!candidate[from]) from++;int to=from;while(to<s.length&&candidate[to]) to++;
                if(from<to&&s[to-1]-s[from]>=48) for(int i=from;i<to;i++) if(s[i]-s[from]>=6&&s[to-1]-s[i]>=6) ledge[i]=true;
                from=Math.max(to,from+1);
            }
            double bwFrom=Double.NaN,bwTo=Double.NaN,best=0;
            for(int from=0;from<s.length;) {
                while(from<s.length&&!ledge[from])from++;int to=from;while(to<s.length&&ledge[to])to++;
                if(from<to) {double length=s[to-1]-s[from];if(length>best){best=length;double middle=(s[from]+s[to-1])*.5;bwFrom=middle-12;bwTo=middle+12;}}
                from=Math.max(to,from+1);
            }
            backwaterFrom=bwFrom;backwaterTo=bwTo;
            // A planned ledge is authored passage geometry, not a decoration hint. Give its selected bank enough
            // section width for a two-block-thick raster strip before any Column is sampled.
            for(int i=0;i<s.length;i++) if(ledge[i]) {
                float extra=!Double.isNaN(backwaterFrom)&&s[i]>=backwaterFrom-3&&s[i]<=backwaterTo+3?5.2f:3.2f;
                if(ledgeSide<0) left[i]=Math.max(left[i],half[i]+extra);else right[i]=Math.max(right[i],half[i]+extra);
            }
        }
        private double ledgeScore(int bank) {
            double score=0;for(int i=1;i<s.length;i++) if(ledgeVertex(i,bank)) score+=s[i]-s[i-1];return score;
        }
        private boolean ledgeVertex(int i,int bank) {
            if((bank<0?left[i]:right[i])-half[i]<.75||room[i]<3.5||s[i]<ledgeStart) return false;
            for(var opening:openings) if(Math.abs(s[i]-opening.s())<32) return false;
            return ledgeLevel[i];
        }
        boolean ledgeAt(double at) {int j=segment(this,at);return ledge[j]&&ledge[j+1];}
        boolean backwaterAt(double at){return !Double.isNaN(backwaterFrom)&&at>=backwaterFrom&&at<=backwaterTo;}
    }
    /** One cave river, downstream end first. Arrays are per vertex. For a river that resurges, index 0 sits two blocks
     *  inside the surface river; for one that ends in a sump, index 0 is the far end of its flooded tube. */
    public record SedimentSupply(double routed,double relativeLoad,double gravel,double sand,double silt,double clay,
                                 Sediment dominant) {
        /** Total mobile grain leaving the source cell, in SedimentTransport's relative model-supply units. */
        public double carried(){return gravel+sand+silt+clay;}
    }
    /** Why an otherwise valid cave-river walk did or did not retain the deep hydraulic profile. */
    public enum DeepGate {ACCEPTED,KARST_SHARE,RELIEF,COAST,NO_DRY_SUMP,REBASED_TO_DATUM,SHORT_CLIMB}
    /** Strongest final water-level rise inside one bounded reach. Vertex indices refer to the immutable final course. */
    public record CompactLoss(int drop,double reach,int lower,int upper) {}
    /** Observation-only accounting of the head available to large falls. Heights and drops are blocks; no flow unit is implied. */
    public record HeadBudget(boolean deepEligible,DeepGate deepGate,int karstVertices,int sampledVertices,double relief,
                             int attempts,int rebases,int initialBase,int finalBase,int targetHead,boolean deepProfile,
                             int totalRise,int maximumStep,CompactLoss max24,CompactLoss max48,CompactLoss max72) {}
    private static final class DeepTrace {
        boolean eligible,profile;DeepGate gate=DeepGate.KARST_SHARE;int karst,vertices,attempts,rebases;
        double relief;int initialBase=Integer.MIN_VALUE,finalBase=Integer.MIN_VALUE,targetHead=Integer.MIN_VALUE;
    }
    public static final class River {
        final int face;final long hash;
        final double[] x,z,s;final int[] level;
        final float[] half,left,right,room,depth,style;
        final double length,covered,grade,sump,discharge;
        final int sourceCell;final SedimentSupply sedimentSupply;final HeadBudget headBudget;
        /** The level of the surface water this river's resurgence was graded to, and how far open sea lay from that
         *  resurgence (infinite where the walk found none within {@link #COAST}). Kept because the water table a river
         *  ends up with is decided by these two before any rimstone step is taken, and a census that cannot see them
         *  cannot tell a table that CLIMBED off the datum from one that never started there. */
        final int mouthLevel;final double seaDist;
        final Opening[] openings;
        final Branch[] branches;final Course course;
        River(int face,long hash,double[] x,double[] z,double[] s,int[] level,float[] half,float[] left,float[] right,
               float[] room,float[] depth,float[] style,double covered,double grade,double sump,double discharge,
               int sourceCell,SedimentSupply sedimentSupply,HeadBudget headBudget,int mouthLevel,
              double seaDist,Opening[] openings,Branch[] branches) {
            this.face=face;this.hash=hash;this.x=x;this.z=z;this.s=s;this.level=level;this.half=half;this.left=left;
            this.right=right;this.room=room;this.depth=depth;this.style=style;this.covered=covered;this.grade=grade;this.sump=sump;
            this.discharge=discharge;this.sourceCell=sourceCell;this.sedimentSupply=sedimentSupply;this.headBudget=headBudget;
            this.mouthLevel=mouthLevel;this.seaDist=seaDist;
            this.openings=openings;this.branches=branches;length=s[s.length-1];
            course=new Course(x,z,s,level,half,left,right,room,depth,style,covered,sump,
                    Math.max(covered+32,Double.isNaN(sump)?Double.NEGATIVE_INFINITY:sump+32),openings,hash);
        }
        /** The surface water the resurgence was graded to, and the distance to open sea from it. */
        public int mouthLevel() {return mouthLevel;}
        public double seaDist() {return seaDist;}
        public int face() {return face;}
        public long id() {return hash;}
        public int vertices() {return x.length;}
        public double x(int i) {return x[i];}
        public double z(int i) {return z[i];}
        public double s(int i) {return s[i];}
        public int level(int i) {return level[i];}
        public double half(int i) {return half[i];}
        public double room(int i) {return room[i];}
        public double side(int i) {return Math.max(left[i],right[i]);}
        public double depth(int i) {return depth[i];}
        public double length() {return length;}
        /** Arc length at which the passage first goes under a full roof: the mouth is everything before it. */
        public double covered() {return covered;}
        public double grade() {return grade;}
        /** Catchment accumulation at this cave river's surface resurgence cell. This is the drainage model's
         *  precipitation-weighted routed-flow proxy, not a discharge measured in cubic metres per second. */
        public double discharge() {return discharge;}
        /** Coarse drainage cell of the surface reach where this cave river resurges. */
        public int sourceCell(){return sourceCell;}
        /** Routed sediment available at the resurgence. Values are dimensionless model proxies: {@code routed} is
         *  Drainage's catchment supply, {@code relativeLoad} is sediment per routed flow, and the four fractions are
         *  mobile grain leaving the source cell. They are suitable for relative feature sizing, not mass units. */
        public SedimentSupply sedimentSupply(){return sedimentSupply;}
        /** Final-profile accounting used by bounded fall diagnostics and previews. It does not alter river geometry. */
        public HeadBudget headBudget(){return headBudget;}
        /** Arc length of the sump, where the roof comes down to the water and the passage floods below it; NaN for a
         *  river that resurges. Everything downstream of it is a flooded tube. */
        public double sump() {return sump;}
        public boolean resurges() {return Double.isNaN(sump);}
        /** RR-10: {face, mouthX, mouthZ, riverX, riverZ}, face-local blocks: where the passage first goes under a full roof (the
         *  resurgence mouth) and vertex 0, two blocks inside the surface river. The decoration in front of the mouth reads these. */
        public double[] mouth() {
            int j=segment(covered);double t=Noise.clamp((covered-s[j])/Math.max(1e-9,s[j+1]-s[j]),0,1);
            return new double[]{face,x[j]+(x[j+1]-x[j])*t,z[j]+(z[j+1]-z[j])*t,x[0],z[0]};
        }
        public List<Opening> openings() {return List.of(openings);}
        /** Tributaries cut as part of this feature. Their vertex zero is the exact trunk confluence. */
        public List<Branch> branches() {return List.of(branches);}
        int segment(double at) {
            int lo=0,hi=s.length-1;
            if(at<=s[0]) return 0;
            if(at>=s[hi]) return hi-1;
            while(hi-lo>1) {int mid=(lo+hi)>>>1;if(s[mid]<=at) lo=mid;else hi=mid;}
            return lo;
        }
        /** The water level at an arc length: a step at the midpoint of every segment whose ends differ. */
        public int levelAt(double at) {
            int j=segment(at);
            return at<(s[j]+s[j+1])*.5?level[j]:level[j+1];
        }
        double interp(float[] field,double at) {
            int j=segment(at);double t=Noise.clamp((at-s[j])/Math.max(1e-9,s[j+1]-s[j]),0,1);
            return field[j]+(field[j+1]-field[j])*t;
        }
        /** Arc distance from here to the nearest daylight: the mouth, or an opening. */
        public double entrance(double at) {
            double best=Math.max(0,at-covered);
            for(var o:openings) best=Math.min(best,Math.abs(at-o.s()));
            return best;
        }
    }
    /** A side stream whose catchment is one direct, distinct contributor at a real upstream {@link Drainage} fork.
     *  {@link #receivingCell()} is that fork cell. The cave begins at a trunk confluence and climbs monotonically
     *  to a swallet inside the contributor's upstream tree. */
    public static final class Branch {
        final int contributor,receivingCell,headCell;final long hash;final double confluence,discharge;
        final double[] x,z,s;final int[] level;final float[] half,left,right,room,depth,style;final Opening[] openings;final Course course;
        Branch(int contributor,int receivingCell,int headCell,double discharge,long hash,double confluence,double[] x,double[] z,double[] s,int[] level,
               float[] half,float[] left,float[] right,float[] room,float[] depth,float[] style,Opening[] openings) {
            this.contributor=contributor;this.receivingCell=receivingCell;this.headCell=headCell;this.discharge=discharge;
            this.hash=hash;this.confluence=confluence;
            this.x=x;this.z=z;this.s=s;this.level=level;this.half=half;this.left=left;this.right=right;
            this.room=room;this.depth=depth;this.style=style;this.openings=openings;
            course=new Course(x,z,s,level,half,left,right,room,depth,style,Double.NEGATIVE_INFINITY,Double.NaN,32,openings,hash);
        }
        public int contributor() {return contributor;}public int receivingCell() {return receivingCell;}
        /** Exact routed drainage cell containing this accepted branch's daylight recharge opening. */
        public int headCell() {return headCell;}
        /** Drainage accumulation of the distinct contributor that supplies this branch; a relative flow proxy, not SI discharge. */
        public double discharge() {return discharge;}
        public long id() {return hash;}public double confluence() {return confluence;}public int vertices() {return x.length;}
        public double x(int i) {return x[i];}public double z(int i) {return z[i];}public double s(int i) {return s[i];}
        public int level(int i) {return level[i];}public double half(int i) {return half[i];}public double room(int i) {return room[i];}
        public double length() {return s[s.length-1];}public int levelAt(double at) {return CaveRivers.levelAt(course,at);}
        public List<Opening> openings() {return List.of(openings);}
    }
    private static int segment(Course c,double at) {
        double[] s=c.s;int lo=0,hi=s.length-1;if(at<=s[0]) return 0;if(at>=s[hi]) return hi-1;
        while(hi-lo>1) {int mid=(lo+hi)>>>1;if(s[mid]<=at) lo=mid;else hi=mid;}return lo;
    }
    private static int levelAt(Course c,double at) {
        int j=segment(c,at);return at<(c.s[j]+c.s[j+1])*.5?c.level[j]:c.level[j+1];
    }
    private static double interp(Course c,float[] field,double at) {
        int j=segment(c,at);double[] s=c.s;double t=Noise.clamp((at-s[j])/Math.max(1e-9,s[j+1]-s[j]),0,1);
        return field[j]+(field[j+1]-field[j])*t;
    }
    private static double entrance(Course c,double at) {
        double best=Math.max(0,at-c.covered);for(var o:c.openings) best=Math.min(best,Math.abs(at-o.s()));return best;
    }
    private record Tile(River[] rivers,Map<Long,long[]> bins) {}
    private static final Tile EMPTY=new Tile(new River[0],Map.of());

    // ---- Coordinates ----
    /** Face-local block coordinates of a world block column, or null off the planet. */
    private double[] local(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        if(u<-1||u>=1||v<-1||v>=1) return null;
        return new double[]{p.face(),(u+1)*side*.5,(v+1)*side*.5};
    }
    /** World block X/Z of a face-local point, for reports: the tile the face occupies in block space. */
    public double[] world(int face,double lx,double lz) {
        if(model.config.topology()==PlanetConfig.Topology.CUBE) return CubeAtlas.world(side,face,lx*2/side-1,lz*2/side-1);
        return new double[]{lx-side*.5,lz-side*.5};
    }
    private PlanetModel.Sample sampleLocal(int face,double lx,double lz) {return model.sampleFace(face,lx*2/side-1,lz*2/side-1);}
    /** Whether the generator puts water blocks in this column: fillSurfaceWater fills from the block above the ground
     *  to the water plane, so a finite plane at or under the ground is a dry column. */
    static boolean wet(PlanetModel.Sample s) {return Double.isFinite(s.water())&&Math.floor(s.water())>Math.floor(s.height());}
    private boolean insideMargin(double lx,double lz) {return lx>=MARGIN&&lz>=MARGIN&&lx<=side-MARGIN&&lz<=side-MARGIN;}
    private static long key(int face,int tx,int tz) {return ((long)face<<42)^((long)tx<<21)^(tz&0x1FFFFFL);}
    private static long bin(int bx,int bz) {return ((long)bx<<32)^(bz&0xFFFFFFFFL);}
    private static int branchRef(int branch,int segment) {return REF_BRANCH|(branch&REF_PATH_MASK)<<REF_PATH_SHIFT|(segment&REF_SEGMENT_MASK);}
    private static int openingRef(int path,int opening) {return REF_OPENING|(path&REF_PATH_MASK)<<REF_PATH_SHIFT|(opening&REF_SEGMENT_MASK);}
    private static int refPath(int ref) {return ref>>>REF_PATH_SHIFT&REF_PATH_MASK;}
    private static int refItem(int ref) {return ref&REF_SEGMENT_MASK;}
    private int cell(int face,double lx,double lz) {
        return MaterialBoundary.cell(grid,seed,face,lx/model.config.cellWidth()-.5,lz/model.config.cellWidth()-.5);
    }
    /** Soluble country: a carbonate province, read through the same irregular material contact the rock is. */
    boolean soluble(int face,double lx,double lz) {return model.geology.province(cell(face,lx,lz))==Geology.Province.CARBONATE;}
    /** The rock unit at a face-local point and height, for R199's measure and for painting the walls. */
    public Lithology.Unit unit(int face,double lx,double lz,double y) {
        return model.lithology.profile(cell(face,lx,lz),face,lx*2/side-1,lz*2/side-1).at(y);
    }
    public static boolean soluble(Lithology.Unit unit) {return SolubleBeds.soluble(unit);}

    // ---- Resurgences ----
    private List<Candidate> raw(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=tiles||tz>=tiles) return List.of();
        return await(raw,key(face,tx,tz),()->enumerate(face,tx,tz));
    }
    /** The answer for a key: the one thread that claims the key computes it with no lock held, the others join its future.
     *  A failed computation is withdrawn, so the next asker tries again, and every waiter sees the failure. */
    private static <T> T await(Map<Long,CompletableFuture<T>> map,long k,java.util.function.Supplier<T> compute) {
        var f=map.get(k);
        if(f==null) {
            var fresh=new CompletableFuture<T>();
            f=map.putIfAbsent(k,fresh);
            if(f==null) {
                try {
                    T result=compute.get();
                    fresh.complete(result);
                    return result;
                } catch(RuntimeException|Error failure) {
                    map.remove(k,fresh);
                    fresh.completeExceptionally(failure);
                    throw failure;
                }
            }
        }
        return CacheWait.join(f);
    }
    /** Every resurgence candidate whose point lies in one tile. Only the surface river and its rock are read. */
    private List<Candidate> enumerate(int face,int tx,int tz) {
        var rivers=model.rivers;double cw=model.config.cellWidth();int n=grid.n;
        int gx0=Math.max(0,(int)Math.floor(tx*TILE/cw)-2),gx1=Math.min(n-1,(int)Math.ceil((tx+1)*TILE/cw)+2);
        int gz0=Math.max(0,(int)Math.floor(tz*TILE/cw)-2),gz1=Math.min(n-1,(int)Math.ceil((tz+1)*TILE/cw)+2);
        var out=new ArrayList<Candidate>();
        for(int gz=gz0;gz<=gz1;gz++) for(int gx=gx0;gx<=gx1;gx++) {
            int from=grid.index(face,gx,gz);
            if(!rivers.contains(from)||grid.face(from)!=face) continue;
            // The resurgence is at the foot of the karst, not in it: the valley a trunk river runs in is usually
            // floored with its own alluvium, and the limestone is the upland beside it. Requiring the river's own
            // cell to be carbonate found 15 candidates on SMALL at seed 847 and walked 4 rivers out of them.
            boolean karst=false;
            for(int dz=-2;dz<=2&&!karst;dz++) for(int dx=-2;dx<=2&&!karst;dx++)
                karst=model.geology.province(grid.neighbor(from,dx,dz))==Geology.Province.CARBONATE;
            seen++;
            if(!karst) continue;
            inKarst++;
            // A fall, a rapid or a flared estuary is not a reach a cave stream can be graded into quietly.
            if(rivers.waterfall(from)!=null||rivers.rapid(from)!=null||rivers.estuary(from)>0) continue;
            long h=Noise.mix(seed^0x5CA7E11C0FFEEL^(long)from*0x9E3779B97F4A7C15L);
            // Per metre of river rather than per cell, so the density on the ground is the same on every preset:
            // a cell is 64 m on SMALL and 1024 m on VERY_LARGE.
            int k=(int)Math.floor(rivers.reachLength(from)/SPACING+Noise.unit(h));
            for(int j=0;j<k;j++) {
                long hj=Noise.mix(h^(j+1)*0xD1B54A32D192ED03L);
                double t=(j+.15+.7*Noise.unit(hj))/k;
                if(t<.08||t>.92) continue;
                var p=rivers.point(from,t);
                if(!(p.water()>=sea+2)) continue;
                double lx=(p.x()+.5)*cw,lz=(p.z()+.5)*cw;
                lx-=side*Math.floor(lx/side);lz-=side*Math.floor(lz/side);
                if((int)Math.floor(lx/TILE)!=tx||(int)Math.floor(lz/TILE)!=tz||!insideMargin(lx,lz)) continue;
                var a=rivers.point(from,Math.max(0,t-.03));var b=rivers.point(from,Math.min(1,t+.03));
                double vx=b.x()-a.x(),vz=b.z()-a.z(),len=Math.hypot(vx,vz);
                if(len<1e-9) continue;
                // R251. The cave comes in from the bank the limestone is on. The side used to be a coin, and where the karst lay
                // across the valley the walk crossed sixty blocks of insoluble ground and stopped there, the length the most common
                // river had: a tenth of LARGE's rivers were 63 blocks or shorter. A tie, karst on both sides or neither, is the coin.
                double ux=vx/len,uz=vz/len;int left=0,right=0;
                for(double d:new double[]{50,110,150}) {left+=soluble(face,lx-uz*d,lz+ux*d)?1:0;right+=soluble(face,lx+uz*d,lz-ux*d)?1:0;}
                // And with no limestone within 150 blocks of either bank there is no cave to come from: half the walks that stopped
                // at the carbonate's edge had never been on it, and left a stub of passage in insoluble rock.
                if(left+right==0) continue;
                int bank=left>right?1:right>left?-1:(hj>>>40&1)==0?1:-1;
                // A resurgence needs a hillside to come out of: dry ground up its bank standing high enough over the river for a
                // passage to run under a full roof. One with none within 300 blocks is no resurgence, and one whose hillside is
                // near outranks one whose hillside is far when two are too close to both be kept. The separation used to go to the
                // lower hash alone, and a point whose walk would never go under cover still took its neighbours' ground. That is
                // how SMALL lost its longest cave river, and with it nearly every glow-worm colony on the planet, when Algorithm 66
                // regraded the tributaries: a candidate on a changed reach 143 blocks away, whose own walk never found cover,
                // suppressed a 268-block river whose passage is under cover 34 blocks in (GlowCaveBlockTests' carved-column
                // checks have failed since). Read from this candidate alone, so the separation stays a pure function of points.
                double cover=hillside(face,lx,lz,-uz*bank,ux*bank,p.water());
                if(!Double.isFinite(cover)) {noHillside++;continue;}
                out.add(new Candidate(face,from,j,lx,lz,ux,uz,bank,Noise.mix(hj^0x2545F4914F6CDD1DL),(int)Math.floor(cover/COVER_BIN)));
            }
        }
        return out;
    }
    /** How far up a bank, along its normal or thirty degrees either side of it (the walk's first heading and how far it
     *  wanders), dry ground first stands a low arch and a full roof over a river's water; infinite past 300 blocks. */
    private double hillside(int face,double lx,double lz,double nx,double nz,double water) {
        for(double d=30;d<=300;d+=15) for(double turn:new double[]{0,.5,-.5}) {
            double cos=Math.cos(turn),sin=Math.sin(turn),rx=nx*cos-nz*sin,rz=nx*sin+nz*cos;
            var q=sampleLocal(face,lx+rx*d,lz+rz*d);
            if(!Double.isFinite(q.water())&&q.height()-Math.floor(water)-ceiling(3)>=ROOF) return d;
        }
        return Double.POSITIVE_INFINITY;
    }
    /** Candidates that survive the separation rule: dropped when a candidate within {@link #SEPARATION} has a
     *  lower hash. Decided pairwise from points, so it is the same whichever tile is asked first. */
    private List<Candidate> kept(int face,int tx,int tz) {
        var mine=raw(face,tx,tz);if(mine.isEmpty()) return mine;
        var out=new ArrayList<Candidate>();
        for(var c:mine) {
            boolean keep=true;
            for(int dz=-1;dz<=1&&keep;dz++) for(int dx=-1;dx<=1&&keep;dx++)
                for(var o:raw(face,tx+dx,tz+dz)) if(o!=c&&o.outranks(c)&&Math.hypot(o.x()-c.x(),o.z()-c.z())<SEPARATION) {keep=false;break;}
            if(keep) out.add(c);
        }
        return out;
    }

    // ---- Tiles ----
    private Tile tile(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=tiles||tz>=tiles) return EMPTY;
        long k=key(face,tx,tz);
        var held=built.get(k);
        if(held!=null) return CacheWait.join(held);
        // Bounded: a pure function of position, so eviction costs a rebuild and never a different answer. Only a COMPLETED
        // future goes: one still being computed has waiters on it.
        if(built.size()>512) built.values().removeIf(CompletableFuture::isDone);
        // The 49-tile prefetch is run BEFORE the entry is claimed, never under it.
        prefetch(face,tx,tz);
        return await(built,k,()->build(face,tx,tz));
    }
    private boolean prepared(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=tiles||tz>=tiles) return false;
        var neighbor=built.get(key(face,tx,tz));
        return neighbor!=null&&neighbor.state()==CompletableFuture.State.SUCCESS;
    }
    private void prefetch(int face,int tx,int tz) {
        // Every completed owner has already resolved its entire 7x7 raw square.
        // Unlike built, raw retains successful entries for the model's lifetime.
        // An adjacent owner therefore leaves just the far strip, two perpendicular
        // owners leave one corner, and opposite owners cover the whole square.
        // Never wait on a neighbor. A missing or evicted owner proves nothing.
        int x0=prepared(face,tx-1,tz)?tx+3:Math.max(0,tx-3);
        int x1=prepared(face,tx+1,tz)?tx-3:Math.min(tiles-1,tx+3);
        if(x0>x1) return;
        int z0=prepared(face,tx,tz-1)?tz+3:Math.max(0,tz-3);
        int z1=prepared(face,tx,tz+1)?tz-3:Math.min(tiles-1,tz+3);
        if(z0>z1) return;
        int width=x1-x0+1,count=width*(z1-z0+1);
        if(count==1) raw(face,x0,z0);
        else java.util.stream.IntStream.range(0,count).parallel().forEach(i->raw(face,x0+i%width,z0+i/width));
    }
    private Tile build(int face,int tx,int tz) {
        var own=kept(face,tx,tz);
        if(own.isEmpty()) return EMPTY;
        var near=new ArrayList<Candidate>();
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) near.addAll(dx==0&&dz==0?own:kept(face,tx+dx,tz+dz));
        var rivers=new ArrayList<River>();
        for(var c:own) {var r=river(c,near);if(r!=null) rivers.add(r);}
        if(rivers.isEmpty()) return EMPTY;
        var bins=new HashMap<Long,long[]>();
        for(int ri=0;ri<rivers.size();ri++) {
            var r=rivers.get(ri);
            for(int j=0;j+1<r.x.length;j++) {
                double x0=Math.min(r.x[j],r.x[j+1])-REACH,x1=Math.max(r.x[j],r.x[j+1])+REACH;
                double z0=Math.min(r.z[j],r.z[j+1])-REACH,z1=Math.max(r.z[j],r.z[j+1])+REACH;
                register(bins,x0,z0,x1,z1,(long)ri<<32|j);
            }
            for(int o=0;o<r.openings.length;o++) {
                var op=r.openings[o];double reach=op.radius()*1.3+REACH*.6;
                register(bins,op.x()-reach,op.z()-reach,op.x()+reach,op.z()+reach,(long)ri<<32|(openingRef(0,o)&0xFFFFFFFFL));
            }
            for(int bi=0;bi<r.branches.length;bi++) {
                var b=r.branches[bi];
                for(int j=0;j+1<b.x.length;j++) {
                    double x0=Math.min(b.x[j],b.x[j+1])-REACH,x1=Math.max(b.x[j],b.x[j+1])+REACH;
                    double z0=Math.min(b.z[j],b.z[j+1])-REACH,z1=Math.max(b.z[j],b.z[j+1])+REACH;
                    register(bins,x0,z0,x1,z1,(long)ri<<32|(branchRef(bi,j)&0xFFFFFFFFL));
                }
                for(int o=0;o<b.openings.length;o++) {
                    var op=b.openings[o];double reach=op.radius()*1.3+REACH*.6;
                    register(bins,op.x()-reach,op.z()-reach,op.x()+reach,op.z()+reach,
                            (long)ri<<32|(openingRef(bi+1,o)&0xFFFFFFFFL));
                }
            }
        }
        return new Tile(rivers.toArray(River[]::new),bins);
    }
    private static void register(Map<Long,long[]> bins,double x0,double z0,double x1,double z1,long entry) {
        for(int bz=(int)Math.floor(z0/BIN);bz<=(int)Math.floor(z1/BIN);bz++)
            for(int bx=(int)Math.floor(x0/BIN);bx<=(int)Math.floor(x1/BIN);bx++)
                bins.merge(bin(bx,bz),new long[]{entry},(a,b)->{var c=Arrays.copyOf(a,a.length+1);c[a.length]=b[0];return c;});
    }
    /** Every river on one face, for tests and reports. Builds every tile; do not call from generation. */
    public List<River> all(int face) {
        var out=new ArrayList<River>();
        for(int tz=0;tz<tiles;tz++) for(int tx=0;tx<tiles;tx++) out.addAll(List.of(tile(face,tx,tz).rivers()));
        return out;
    }
    public List<River> all() {
        var out=new ArrayList<River>();
        for(int f=0;f<model.config.faces();f++) out.addAll(all(f));
        return out;
    }
    /** R268. The rivers whose resurgences lie in one face tile, built on demand exactly as the generator builds it, for a
     *  landform sited on a passage rather than on a column ({@link Tiankengs}). */
    List<River> tileRivers(int face,int tx,int tz) {return List.of(tile(face,tx,tz).rivers());}
    /** Bounded owner-tile inventory for diagnostics and source previews. Generation must keep using local queries. */
    public List<River> riversInTiles(int face,int minTileX,int minTileZ,int maxTileX,int maxTileZ) {
        long count=(long)(maxTileX-minTileX+1)*(maxTileZ-minTileZ+1);
        if(count<1||count>64)throw new IllegalArgumentException("river diagnostic window must contain 1..64 owner tiles");
        var out=new HashMap<Long,River>();
        for(int tz=minTileZ;tz<=maxTileZ;tz++)for(int tx=minTileX;tx<=maxTileX;tx++)
            for(var river:tileRivers(face,tx,tz))out.put(river.id(),river);
        return out.values().stream().sorted(Comparator.comparingLong(River::id)).toList();
    }
    /** R268. Face-local block coordinates of a world block column, or null off the planet, and how many tiles a face holds. */
    double[] faceLocal(double blockX,double blockZ) {return local(blockX,blockZ);}
    int tileCount() {return tiles;}
    /** R247. The rivers whose resurgences lie in the one tile holding a block column, built on demand exactly as the
     *  generator builds it, for the locator: {@link #all()} walks every tile of the face, which on VERY_LARGE is a million
     *  of them. Empty off the planet. River coordinates are face-local; {@link #world} turns them into blocks. */
    public List<River> tileRivers(double blockX,double blockZ) {
        int face=0;double lx,lz;
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {
            double[] p=local(blockX,blockZ);if(p==null) return List.of();
            face=(int)p[0];lx=p[1];lz=p[2];
        } else {
            lx=blockX+side*.5;lz=blockZ+side*.5;
            if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {lx-=side*Math.floor(lx/side);lz-=side*Math.floor(lz/side);}
            else if(lx<0||lz<0||lx>=side||lz>=side) return List.of();
        }
        return List.of(tile(face,(int)Math.floor(lx/TILE),(int)Math.floor(lz/TILE)).rivers());
    }

    // ---- Walking a river up from its mouth ----
    private static double wrapAngle(double a) {return a-2*Math.PI*Math.floor((a+Math.PI)/(2*Math.PI));}
    /** The highest a passage outline can reach above its water for a given headroom, once the roof noise in
     *  {@link Column#outline} is added, and the inverse. The profile reserves rock over THIS, not over the nominal
     *  headroom: reserving over the nominal one let the frayed roof of a wide passage come within three blocks of
     *  the ground column after column, and the column rule then opened a 359-block river hall to the sky along
     *  nearly its whole length. */
    static double ceiling(double room) {return room*1.14+1.3;}
    static double room(double rise) {return (rise-1.3)/1.14;}
    /** How far into a wide section an arc length is, 0 to 1: a flat top between smooth ramps a third of the section
     *  long at most, so the river opens out and narrows again rather than bulging at a point. The ramp is six blocks of
     *  arc per block of the section's width, up to two fifths of the section: at a flat twenty-five, and then forty-five, a
     *  stream two blocks wide flared to twenty within a few dozen blocks and the planform read it as a bottle neck. */
    private static double wide(double at,double[] start,double[] end,double width) {
        double open=0;
        for(int k=0;k<start.length;k++) {
            double ramp=Math.min(6*width,(end[k]-start[k])*.4);
            open=Math.max(open,Noise.smooth(Noise.clamp((at-start[k])/ramp,0,1))*Noise.smooth(Noise.clamp((end[k]-at)/ramp,0,1)));
        }
        return open;
    }
    /** Whether no surface water lies within a radius of a point: its centre and two rings of twelve. */
    private boolean dryAround(int face,double cx,double cz,double radius) {
        if(Double.isFinite(sampleLocal(face,cx,cz).water())) return false;
        for(int k=0;k<12;k++) {
            double a=k*Math.PI/6;
            for(double r:new double[]{radius*.5,radius}) if(Double.isFinite(sampleLocal(face,cx+Math.cos(a)*r,cz+Math.sin(a)*r).water())) return false;
        }
        return true;
    }
    /** R243: whether the rock and ground a walk crossed make a deep river: see {@link #DEEP_RELIEF}. */
    private boolean deep(int face,double[] x,double[] z,List<Double> hs,int n,DeepTrace trace) {
        int karstified=0;double high=Double.NEGATIVE_INFINITY;
        for(int i=0;i<n;i++) {
            if(model.lithology.sequence(cell(face,x[i],z[i]))[0]==Lithology.Unit.KARST) karstified++;
            high=Math.max(high,hs.get(i));
        }
        trace.karst=karstified;trace.vertices=n;trace.relief=high-sea;
        if(2*karstified<=n){trace.gate=DeepGate.KARST_SHARE;return false;}
        if(high-sea<DEEP_RELIEF){trace.gate=DeepGate.RELIEF;return false;}
        double cw=model.config.cellWidth();int reach=(int)Math.ceil(DEEP_COAST/cw);
        int gx=(int)Math.round(x[n/2]/cw-.5),gz=(int)Math.round(z[n/2]/cw-.5);
        // Eight blocks over the datum, not at it -- the same bar the sump's own coast test uses, and for the same
        // reason it was raised there: a coastal cell reads ABOVE the waterline in the coarse field while the sampler
        // cuts sea into it, so a bar at sea level calls a river beside a bay an inland one. Left at `<sea` this rule
        // built rivers on a real coast as DEEP karst rivers with their water table up to DEEP_MAX under the datum,
        // which contradicts R243's own reason for the coast clause ("at a coast the water table is held at sea
        // level") and takes those rivers out of the anchialine caves' supply, since a deep river never sumps at a
        // coast. Three of MEDIUM's six coastal sumping rivers at seed 847 had tables at -8, -18 and -28.
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++)
            if(dx*dx+dz*dz<=(reach+.5)*(reach+.5)&&model.height(grid.index(face,gx+dx,gz+dz))<sea+8) {
                trace.gate=DeepGate.COAST;return false;
            }
        trace.eligible=true;trace.gate=DeepGate.NO_DRY_SUMP;return true;
    }
    /** R243: the water profile of a deep river, or null where none fits. Returns the levels for all n vertices, then the
     *  sump's vertex and the vertex the river ends before; fills {@code room} with the headroom the rock allows only when it
     *  succeeds.
     *
     *  Built from the sump up, as the ordinary profile is built from the mouth up, so it never falls going upstream. The sump
     *  is the first vertex far enough in from the valley for its tube, with no surface water over the flood. From there the
     *  water is flat at the base level for twenty blocks, then climbs toward the sink along a curve that is gentle near the
     *  water table and steep under the sink, the way a vadose stream falls from where it sank and then runs out along the
     *  water table: by rimstone steps, cascades of two to five blocks and falls of five to ten, every one capped by the rock
     *  that has to stay over the pool above it and over the plunge chamber below it, as the ordinary profile is. */
    private int[] deepLevels(long h,int face,double[] x,double[] z,double[] arc,List<Double> hs,float[] room,int n,DeepTrace trace) {
        double high=Double.NEGATIVE_INFINITY;for(int i=0;i<n;i++) high=Math.max(high,hs.get(i));
        double below=Math.min(DEEP_MAX,DEEP_BASE+DEEP_PER_RELIEF*(high-sea-DEEP_RELIEF)+DEEP_SPREAD*Noise.unit(h^0x91L));
        int cut=-1;
        for(int i=1;i<n-1&&cut<0;i++) {
            // The whole tube past the first segment, which crosses the bank from inside the surface river: a flood reaching
            // back along it ran under the river, where the generator carves nothing and its seal is never laid.
            if(arc[i]-TUBE-8<arc[1]+6) continue;
            if(arc[i]>arc[n-1]-DEEP_CLIMB) break;
            boolean dry=true;
            for(int k=1;k<n-1&&dry;k++) {
                if(arc[k]<arc[i]-TUBE-8||arc[k]>arc[i]+16) continue;
                double tx=x[k+1]-x[k-1],tz=z[k+1]-z[k-1],len=Math.max(1e-9,Math.hypot(tx,tz));
                for(int d=-8;d<=8&&dry;d+=4) if(Double.isFinite(sampleLocal(face,x[k]-tz/len*d,z[k]+tx/len*d).water())) dry=false;
            }
            if(dry) cut=i;
        }
        if(cut<0){trace.gate=DeepGate.NO_DRY_SUMP;return null;}
        for(int attempt=0;attempt<3;attempt++) {
            trace.attempts=attempt+1;
            int base=(int)Math.floor(sea-below);
            if(base>=sea-3){trace.gate=DeepGate.REBASED_TO_DATUM;return null;}
            // R199 at the pool: down onto the nearest soluble bed, never up toward the datum.
            for(int k=0;k<=12;k++) if(soluble(unit(face,x[cut],z[cut],base-k+1))) {base-=k;break;}
            if(attempt==0)trace.initialBase=base;trace.finalBase=base;
            float[] headroom=room.clone();
            int[] level=new int[n+2];
            int end=n,last=n-1;double lastStep=-1e9,gap=12,insoluble=0;
            double climb=Math.max(1,arc[last]-arc[cut]-20);
            int head=(int)Math.floor(hs.get(last)-ROOF-ceiling(3))-2;
            trace.targetHead=head;
            for(int i=0;i<n;i++) {
                if(i==0||arc[i]<=arc[cut]+20) {level[i]=base;continue;}
                int lvl=level[i-1];double ground=hs.get(i);
                int cap=(int)Math.floor(ground-ROOF-ceiling(headroom[i]))-lvl;
                for(int k=i-1;k>=1&&arc[i]-arc[k]<=CHAMBER+STEP;k--) cap=Math.min(cap,(int)Math.floor(hs.get(k)-ROOF-ceiling(headroom[k]))-lvl);
                // R199, as in the ordinary profile: a waterline in mudstone rides up onto the next soluble bed.
                if(arc[i]-lastStep>=12&&!soluble(unit(face,x[i],z[i],lvl+1))) {
                    for(int k=1;k<=Math.min(cap,12);k++) if(soluble(unit(face,x[i],z[i],lvl+k+1))) {lvl+=k;cap-=k;lastStep=arc[i];break;}
                }
                if(arc[i]-lastStep>=gap) {
                    double f=Noise.clamp((arc[i]-arc[cut]-20)/climb,0,1);
                    int rise=(int)Math.floor(base+(head-base)*f*f-lvl);
                    long hi=Noise.mix(h^0xD4L^i);
                    if(rise>=1&&cap>=1) {
                        double pick=Noise.unit(hi>>>7);
                        int r=rise>=6&&pick<.3?5+(int)(Noise.unit(hi>>>13)*6):pick<.75?2+(int)(Noise.unit(hi>>>13)*4):1;
                        lvl+=Math.min(Math.min(r,rise),cap);lastStep=arc[i];gap=8+22*Noise.unit(hi>>>19);
                    }
                }
                level[i]=lvl;
                double over=ground-lvl;
                if(over-ceiling(headroom[i])<ROOF) headroom[i]=(float)Math.max(3,room(over-ROOF));
                if(over<ceiling(3)+ROOF) {end=i;break;}
                insoluble=soluble(unit(face,x[i],z[i],lvl+1))?0:insoluble+(arc[i]-arc[i-1]);
                if(insoluble>30) {end=Math.max(2,i-(int)Math.round(30/STEP));break;}
            }
            if(end<=cut+2||arc[end-1]-arc[cut]<DEEP_CLIMB*.5){trace.gate=DeepGate.SHORT_CLIMB;return null;}
            // A shaft taller than DEEP_SHAFT from the head pool to the ground is a pit, not a sink: raise the base level by the
            // difference and build again.
            double shaft=hs.get(end-1)-level[end-1];
            if(shaft>DEEP_SHAFT+ROOF&&attempt<2) {trace.rebases++;below-=shaft-DEEP_SHAFT-ROOF;continue;}
            System.arraycopy(headroom,0,room,0,n);
            trace.profile=true;trace.gate=DeepGate.ACCEPTED;
            level[n]=cut;level[n+1]=end;
            return level;
        }
        return null;
    }
    private static HeadBudget headBudget(DeepTrace trace,double[] arc,int[] level,double covered) {
        int maximumStep=0;for(int i=1;i<level.length;i++)maximumStep=Math.max(maximumStep,level[i]-level[i-1]);
        return new HeadBudget(trace.eligible,trace.gate,trace.karst,trace.vertices,trace.relief,
                trace.attempts,trace.rebases,trace.initialBase,trace.finalBase,trace.targetHead,trace.profile,
                level[level.length-1]-level[0],maximumStep,compactLoss(arc,level,covered,24),
                compactLoss(arc,level,covered,48),compactLoss(arc,level,covered,72));
    }
    /** The exact supply gate used by RiverCaveFeatures: downstream vertex under full cover, bounded reach, final levels. */
    private static CompactLoss compactLoss(double[] arc,int[] level,double covered,double limit) {
        int bestDrop=0,bestLower=0,bestUpper=0;double bestReach=0;
        for(int upper=2;upper<level.length;upper++)for(int lower=upper-1;lower>=1;lower--) {
            double reach=arc[upper]-arc[lower];if(reach>limit)break;
            if(!(arc[lower]>covered+32))continue;int drop=level[upper]-level[lower];
            if(drop>bestDrop||drop==bestDrop&&drop>0&&(reach<bestReach-1e-9
                    ||Math.abs(reach-bestReach)<=1e-9&&(lower<bestLower||lower==bestLower&&upper<bestUpper))) {
                bestDrop=drop;bestReach=reach;bestLower=lower;bestUpper=upper;
            }
        }
        return new CompactLoss(bestDrop,bestReach,bestLower,bestUpper);
    }
    /** Blocks ahead a walk looks for ground it could not continue over, and the turns it tries toward open ground. */
    static final double LOOK=30;
    private static final double[] TURNS={.35,-.35,.7,-.7,1.05,-1.05,1.4,-1.4};
    /** Whether a walk could go on through a point: the tests the walk itself applies to each step, the cheap ones first. */
    private boolean passable(Candidate c,List<Candidate> near,int face,double nx,double nz,List<Double> xs,List<Double> zs,double reachMax) {
        if(!insideMargin(nx,nz)||!soluble(face,nx,nz)) return false;
        double own=Math.hypot(nx-c.x(),nz-c.z());
        for(var o:near) if(o!=c&&Math.hypot(nx-o.x(),nz-o.z())<own+CLEAR+12) return false;
        for(int i=0;i<xs.size()-(int)Math.ceil((3*reachMax+LOOK)/STEP);i++) if(Math.hypot(nx-xs.get(i),nz-zs.get(i))<2*reachMax+10) return false;
        var q=sampleLocal(face,nx,nz);
        return !Double.isFinite(q.water())&&q.height()>=sea+3&&q.channelDistance()>=2.2;
    }
    /** The turn toward ground the walk can continue over, LOOK blocks ahead: none if straight on is open, else the smallest of
     *  {@link #TURNS} that is, else none, and the walk stops where it would have. */
    private double steer(Candidate c,List<Candidate> near,int face,double cx,double cz,double want,double reachOut,List<Double> xs,List<Double> zs,double reachMax) {
        if(passable(c,near,face,cx+LOOK*Math.cos(want),cz+LOOK*Math.sin(want),xs,zs,reachMax)) return 0;
        for(double turn:TURNS) {
            double a=want+turn;
            if(passable(c,near,face,cx+LOOK*Math.cos(a),cz+LOOK*Math.sin(a),xs,zs,reachMax)
                    &&passable(c,near,face,cx+LOOK*.5*Math.cos(a),cz+LOOK*.5*Math.sin(a),xs,zs,reachMax)) return turn;
        }
        return 0;
    }
    private River river(Candidate c,List<Candidate> near) {
        walked++;
        int face=c.face();long h=Noise.mix(seed^c.hash());
        // 1. Out of the surface river across its bank. The last wet column fixes the level the cave is graded to:
        // it is the water the resurgence actually pours into, so the two are one body at the block level.
        double px=-c.tz()*c.bank(),pz=c.tx()*c.bank();
        double wetX=Double.NaN,wetZ=Double.NaN,dryX=Double.NaN,dryZ=Double.NaN;int mouthLevel=Integer.MIN_VALUE;
        for(double k=0;k<=120;k+=1) {
            double qx=c.x()+px*k,qz=c.z()+pz*k;
            var q=sampleLocal(face,qx,qz);
            if(wet(q)) {wetX=qx;wetZ=qz;mouthLevel=(int)Math.floor(q.water());continue;}
            if(Double.isNaN(wetX)) {rejected[0]++;return null;}
            if(q.channelDistance()>=1.3) {dryX=qx;dryZ=qz;break;}
        }
        if(Double.isNaN(dryX)) {rejected[0]++;return null;}
        // Graded to the HIGHEST water around the entry, not the last sample the walk crossed. A surface river's plane
        // steps a block between neighbouring columns, and where the resurgence sat a block under the river beside it
        // the lips that keep the higher water out sealed the junction entirely -- one mouth in 1,961 on LARGE. A block
        // over a lower neighbour is only water running downhill into the river.
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            var q=sampleLocal(face,Math.floor(wetX)+dx,Math.floor(wetZ)+dz);
            if(wet(q)) mouthLevel=Math.max(mouthLevel,(int)Math.floor(q.water()));
        }
        if(mouthLevel<=sea+1) {rejected[1]++;return null;}
        var xs=new ArrayList<Double>();var zs=new ArrayList<Double>();var hs=new ArrayList<Double>();
        // A two-block overlap can cross a narrow channel and put the
        // resurgence on the opposite bank. Keep the longest wet overlap
        // that meets the downstream water plane within one block.
        int overlap=2;
        while(overlap>=0) {
            var receiver=sampleLocal(face,wetX-px*overlap,wetZ-pz*overlap);
            if(wet(receiver)&&Math.abs((int)Math.floor(receiver.water())-mouthLevel)<=1) break;
            overlap--;
        }
        if(overlap<0) {rejected[0]++;return null;}
        xs.add(wetX-px*overlap);zs.add(wetZ-pz*overlap);hs.add((double)mouthLevel);
        xs.add(dryX);zs.add(dryZ);hs.add(sampleLocal(face,dryX,dryZ).height());
        // 2. Up into the karst. The per-river numbers come first because the bend limit depends on the width.
        double target=MIN_LENGTH+(MAX_LENGTH-MIN_LENGTH)*Math.pow(Noise.unit(h^0x1L),1.25);
        // Full water width: the head of a Pareto distribution, capped. Half of all rivers are under 1.8 blocks wide --
        // a stream a player steps across -- and none of the narrow ones reaches five.
        double width=Math.min(NARROW_MAX,1.25/Math.pow(1-Noise.unit(h^0x2L)*.9995,.46));
        // One river in five opens out into WIDE SECTIONS along part of its course: a broad reach six to eighteen
        // blocks across, which then narrows back to the stream it was. Where the sections go is only known once the
        // walk has ended, so a widened river is walked as if it were wide everywhere: its bends are held to the radius
        // its widest section needs, which keeps the nearest-point projection single-valued wherever a section lands.
        boolean widened=Noise.unit(h^0x60L)<WIDENED;
        double wideWidth=6+12*Math.pow(Noise.unit(h^0x62L),1.6);
        double bias=(Noise.unit(h^0x3L)*2-1)*.5,phase=Noise.unit(h^0x4L)*2*Math.PI;
        double wavelength=Noise.clamp(11*width,34,170);
        double heading=Math.atan2(pz,px),away=heading;
        double reachOut=widened?Math.min(MAX_SIDE,wideWidth*.5*1.22+5.6)+RING:Math.min(MAX_SIDE,width*.5+3.2)+RING;
        double s=Math.hypot(dryX-xs.get(0),dryZ-zs.get(0));
        double cx=dryX,cz=dryZ,reachMax=widened?reachOut:Math.min(MAX_SIDE,width*.5*4+3.2)+RING;
        while(s<target) {
            double gx=model.regionalSurface(face,(cx+20)*2/side-1,cz*2/side-1)-model.regionalSurface(face,(cx-20)*2/side-1,cz*2/side-1);
            double gz=model.regionalSurface(face,cx*2/side-1,(cz+20)*2/side-1)-model.regionalSurface(face,cx*2/side-1,(cz-20)*2/side-1);
            double slope=Math.hypot(gx,gz)/40,uphill=Math.atan2(gz,gx);
            // Up the hydraulic gradient, but never straight up it: a cave follows joints and bedding, so the
            // heading is pulled toward uphill only as hard as the slope is steep, carries a per-river bias,
            // wanders at a couple of hundred metres, and meanders at eleven widths, the wavelength real
            // meanders keep to.
            double base=away+wrapAngle(uphill-away)*Noise.clamp(slope*6,0,.7)+bias;
            double want=base+.75*Noise.value(h^0x5L,s/150,.5,.5)+.5*Math.sin(2*Math.PI*s/wavelength+phase);
            // Steered off a neighbour's ground before it gets there, not stopped at the line: rivers along one
            // valley side are a couple of hundred blocks apart, and without this a bias of forty degrees walked
            // most of them out of their own region within their first hundred blocks.
            double own0=Math.hypot(cx-c.x(),cz-c.z());
            for(var o:near) {
                if(o==c) continue;
                double margin=Math.hypot(cx-o.x(),cz-o.z())-own0-CLEAR;
                if(margin>70) continue;
                double push=Math.atan2(cz-o.z(),cx-o.x());
                want+=wrapAngle(push-want)*Noise.clamp(1-margin/70,0,1)*.8;
            }
            // R251, asked for from play: "i want the average river to be longer". Most walks ended at the first step that would
            // leave the limestone, cross a neighbour's ground or come beside water, although a turn a few steps earlier would have
            // kept them in the karst: 31% of the walks on LARGE stopped where the carbonate did, and 26% more at a neighbour,
            // at water or at a channel. A cave follows the soluble rock and the joints in it round an obstacle rather than into
            // it, so the walk looks ahead and bends toward whichever side stays open, within the same bend limit as always.
            if(s>=24) want+=steer(c,near,face,cx,cz,want,reachOut,xs,zs,reachMax);
            double limit=STEP/(2*reachOut);
            heading+=Noise.clamp(wrapAngle(want-heading),-limit,limit);
            double nx=cx+STEP*Math.cos(heading),nz=cz+STEP*Math.sin(heading);
            if(!insideMargin(nx,nz)) break;
            double own=Math.hypot(nx-c.x(),nz-c.z());boolean owned=true;
            for(var o:near) if(o!=c&&Math.hypot(nx-o.x(),nz-o.z())<own+CLEAR) {owned=false;break;}
            if(!owned) break;
            // Never back toward itself: the envelope of an earlier stretch must stay clear of this one.
            boolean clear=true;
            for(int i=0;i<xs.size()-(int)Math.ceil(3*reachMax/STEP);i++)
                if(Math.hypot(nx-xs.get(i),nz-zs.get(i))<2*reachMax+6) {clear=false;break;}
            if(!clear) break;
            var q=sampleLocal(face,nx,nz);
            if(Double.isFinite(q.water())||q.height()<sea+3) break;
            // Measured in channel widths, so a bar in blocks would be wrong both ways: 2.5 widths is the bank the
            // generator enforces around every channel, which is the ground the carve must not reach into.
            if(s>40&&q.channelDistance()<1.6) break;
            // The sink: the passage stops where the limestone does, which is where a real stream comes off the
            // insoluble ground and goes underground.
            if(s>60&&!soluble(face,nx,nz)) break;
            // Nothing wet beside it either, at the width of the envelope.
            double lx=-Math.sin(heading)*reachOut,lz=Math.cos(heading)*reachOut;
            var l=sampleLocal(face,nx+lx,nz+lz);var r=sampleLocal(face,nx-lx,nz-lz);
            if(s>30&&(Double.isFinite(l.water())||Double.isFinite(r.water())||l.channelDistance()<1.3||r.channelDistance()<1.3)) break;
            s+=STEP;cx=nx;cz=nz;
            xs.add(nx);zs.add(nz);hs.add(Math.min(q.height(),Math.min(l.height(),r.height())));
        }
        int n=xs.size();
        if(n<4) {rejected[2]++;return null;}
        double[] x=new double[n],z=new double[n],arc=new double[n];
        for(int i=0;i<n;i++) {x[i]=xs.get(i);z[i]=zs.get(i);if(i>0) arc[i]=arc[i-1]+Math.hypot(x[i]-x[i-1],z[i]-z[i-1]);}
        double length=arc[n-1];
        if(length<MIN_LENGTH) {rejected[2]++;return null;}
        // 3. The section along the river. Wide sections go in equal slots between a quarter of the length (at most sixty
        // blocks) from the mouth and a sixth of it (at least twenty-five) from the walk's end, each at most eight tenths of
        // its slot and half the river over its share, so a widened river always keeps narrow stream at both ends and
        // between its sections. A river under about eighty blocks has no room for one and stays narrow.
        int sections=widened?1+(Noise.unit(h^0x65L)<.4?1:0)+(Noise.unit(h^0x66L)<.12?1:0):0;
        double wideFrom=Math.min(60,.25*length),wideTo=length-Math.max(25,.15*length);
        if(wideTo-wideFrom<40) sections=0;
        double[] sectionStart=new double[sections],sectionEnd=new double[sections];
        for(int k=0;k<sections;k++) {
            double slot=(wideTo-wideFrom)/sections,span=Math.min(Math.min(slot*.8,.5*length/sections),Math.max(40,.55*(wideTo-wideFrom)/sections)*(.6+.4*Noise.unit(h^(0x70L+k))));
            sectionStart[k]=wideFrom+k*slot+(slot-span)*Noise.unit(h^(0x80L+k));sectionEnd[k]=sectionStart[k]+span;
        }
        float[] half=new float[n],left=new float[n],right=new float[n],room=new float[n],depth=new float[n],style=new float[n],narrowHalf=new float[n];
        for(int i=0;i<n;i++) {
            double at=arc[i],open=wide(at,sectionStart,sectionEnd,wideWidth);
            double grow=.62+.38*(1-at/length);
            double wander=.78+.44*Noise.clamp(.5+.8*Noise.value(h^0xA1L,at/47,.5,.5),0,1);
            double narrow=width*.5*grow*wander;narrowHalf[i]=(float)Noise.clamp(narrow,.75,MAX_HALF);
            half[i]=(float)Noise.clamp(Noise.lerp(narrow,Math.max(narrow,wideWidth*.5*wander),open),.75,MAX_HALF);
            double bl=.3+2.8*Noise.clamp(.5+.9*Noise.value(h^0xB2L,at/38,.5,.5),0,1),br=.3+2.8*Noise.clamp(.5+.9*Noise.value(h^0xB3L,at/41,.5,.5),0,1);
            double bankGain=1+.8*open;
            left[i]=(float)Math.min(MAX_SIDE,half[i]+bl*bankGain);right[i]=(float)Math.min(MAX_SIDE,half[i]+br*bankGain);
            style[i]=(float)Noise.clamp(1.6*Noise.value(h^0xC3L,at/95,.5,.5),-1,1);
            double wide=Math.max(left[i],right[i]);
            double canyon=7+7*Noise.clamp(.5+Noise.value(h^0xC4L,at/30,.5,.5),0,1),tube=Math.max(4,1.5*wide);
            double r0=Noise.lerp(tube,canyon,Noise.smooth(Noise.clamp((style[i]+.35)/.7,0,1)));
            // A wide section is a river hall as well as a wide river: its roof lifts with it, before the rock caps it.
            room[i]=(float)Noise.clamp(Math.max(r0,open*(7+.9*half[i])),3,22);
            depth[i]=(float)Noise.clamp(.9+.42*half[i],1,4.5);
        }
        // 4. The water profile, mouth to head. Never falls going upstream; rises by rimstone steps and, where the
        // grade has banked enough, a waterfall; and is capped everywhere by the rock that has to stay over it.
        // 4a. R243: a deep river, where the rock and the ground make one, falls to its own base level below the datum instead.
        var deepTrace=new DeepTrace();
        int[] deepPlan=deep(face,x,z,hs,n,deepTrace)?deepLevels(h,face,x,z,arc,hs,room,n,deepTrace):null;
        int[] level=new int[n];level[0]=mouthLevel;level[1]=mouthLevel;
        double grade=.005+.016*Noise.unit(h^0xD1L),covered=Double.NaN,lastStep=-1e9,gap=28+40*Noise.unit(h^0xD2L);
        int end=n;double insoluble=0;
        int deepCut=-1;
        if(deepPlan!=null) {level=Arrays.copyOf(deepPlan,n);deepCut=deepPlan[n];end=deepPlan[n+1];covered=arc[deepCut];}
        else {room[0]=(float)Math.min(room[0],MOUTH);room[1]=(float)Math.min(room[1],MOUTH);}
        for(int i=1;i<n&&deepPlan==null;i++) {
            int lvl=level[i-1];double ground=hs.get(i);
            // How far the water may rise here: the roof over this vertex, and over the plunge chamber a rise would
            // lift the roof of for CHAMBER blocks downstream.
            int cap=(int)Math.floor(ground-ROOF-ceiling(room[i]))-lvl;
            for(int k=i-1;k>=1&&arc[i]-arc[k]<=CHAMBER+STEP;k--) cap=Math.min(cap,(int)Math.floor(hs.get(k)-ROOF-ceiling(room[k]))-lvl);
            // R199. A cave stream cannot dissolve mudstone, so where its waterline would run in a mudstone bed it
            // rides on top of that bed instead, and reaches the level below by falling through it -- which is where
            // the waterfalls in a real river cave are. Without this the waterline sat in insoluble rock for 22% of
            // covered length on LARGE, one bed in five of each carbonate column.
            if(i>1&&!Double.isNaN(covered)&&arc[i]-lastStep>=12&&!soluble(unit(face,x[i],z[i],lvl+1))) {
                for(int k=1;k<=Math.min(cap,12);k++) if(soluble(unit(face,x[i],z[i],lvl+k+1))) {lvl+=k;cap-=k;lastStep=arc[i];break;}
            }
            if(i>1&&!Double.isNaN(covered)&&arc[i]-lastStep>=gap) {
                int rise=(int)Math.floor(mouthLevel+grade*(arc[i]-covered)-lvl);
                long hi=Noise.mix(h^0xD3L^i);
                if(rise>=1&&cap>=1&&Noise.unit(hi)>.18) {
                    int r=Noise.unit(hi>>>7)<.3?Math.min(rise,2+(int)(Noise.unit(hi>>>13)*4)):1;
                    lvl+=Math.min(r,cap);lastStep=arc[i];gap=22+50*Noise.unit(hi>>>19);
                }
            }
            level[i]=lvl;
            double over=ground-lvl;
            if(Double.isNaN(covered)) {
                // Covered once a low arch fits under a full roof; the headroom the section wanted is then clamped
                // to what the rock allows, as it is everywhere downstream of here.
                if(i>1&&over-ceiling(3)>=ROOF) {covered=arc[i];room[i]=(float)Math.min(room[i],room(over-ROOF));}
                // A mouth that stays open for more than a few dozen blocks is a canal across the floodplain.
                else if(arc[i]-arc[1]>150) {rejected[3]++;return null;}
                // R243. Until it is under cover the passage is a low arch over the water, not the full section: the cut is opened
                // wherever the roof over the section would be thinner than a slab, and over a canyon's fourteen blocks of headroom
                // that was every column until the ground stood fifteen blocks over the water, a trench walled in bare rock.
                else room[i]=(float)Math.min(room[i],MOUTH);
            } else {
                if(over-ceiling(room[i])<ROOF) room[i]=(float)Math.max(3,room(over-ROOF));
                // The ground has come down to meet the water: that hollow is where the stream sank, so the river
                // ends one vertex short of it rather than spilling out.
                if(over<ceiling(3)+ROOF) {end=i;break;}
                // And where it is stuck in a mudstone bed with no roof left to perch into, the limestone has run out
                // under it: a real passage ends there in a sump, so this one ends at its shaft instead.
                insoluble=soluble(unit(face,x[i],z[i],lvl+1))?0:insoluble+(arc[i]-arc[i-1]);
                if(insoluble>30) {end=Math.max(2,i-(int)Math.round(30/STEP));break;}
            }
        }
        if(Double.isNaN(covered)||end<4||arc[end-1]<MIN_LENGTH) {rejected[3]++;return null;}
        if(end<n) {
            x=Arrays.copyOf(x,end);z=Arrays.copyOf(z,end);arc=Arrays.copyOf(arc,end);level=Arrays.copyOf(level,end);
            half=Arrays.copyOf(half,end);left=Arrays.copyOf(left,end);right=Arrays.copyOf(right,end);
            room=Arrays.copyOf(room,end);depth=Arrays.copyOf(depth,end);style=Arrays.copyOf(style,end);narrowHalf=Arrays.copyOf(narrowHalf,end);n=end;length=arc[n-1];
        }
        // The pool at the foot of the shaft is one level. A step inside the pool's radius held the pool's water at the
        // upper level over columns where the passage below the step is air -- the one leak in 1.45 million source blocks
        // after this refinement. Levelling the last fourteen blocks DOWN to the level they start at keeps the profile
        // non-decreasing, since nothing upstream of them remains to be lower than they are.
        for(int i=0;i<n;i++) if(arc[i]>=length-14) {for(int k=i+1;k<n;k++) level[k]=level[i];break;}
        // The head narrows into the pool at the foot of its shaft. Applied after truncation, against the length
        // the river actually ended with.
        for(int i=0;i<n;i++) {
            double fade=.55+.45*Noise.smooth(Noise.clamp((length-arc[i])/50,0,1));
            half[i]=(float)Math.max(.75,half[i]*fade);narrowHalf[i]=(float)Math.max(.75,narrowHalf[i]*fade);
        }
        // 4b. Not every cave river resurges. Many real ones end in a SUMP: the roof comes down to the water, the passage
        // floods below the water table and goes on out of reach. Such a river is this one with everything downstream of
        // a point well under the hill taken away, save a flooded tube diving below that point.
        //
        // The level it keeps is the water table's, not a surface river's grade. Under a valley side the water table is
        // graded to the valley's river and climbs gently away from it, and that is the line this profile already is:
        // the level at the sump is the table there, carried up from the base level by the same rise the passage has.
        // Nothing downstream of the sump is open to the air, so no water in it can be seen to rise; upstream it is the
        // same never-falling profile it always was.
        double sump=Double.NaN;
        // Defer fine coastal sampling until after the cover and length gates.
        boolean coast=false,ocean=false;double seaDist=Double.POSITIVE_INFINITY;
        double cw=model.config.cellWidth();int reach=(int)Math.ceil((COAST+cw)/cw);
        int gx=(int)Math.round(x[0]/cw-.5),gz=(int)Math.round(z[0]/cw-.5);
        for(int dz=-reach;dz<=reach&&!ocean;dz++) for(int dx=-reach;dx<=reach&&!ocean;dx++) ocean=model.height(grid.index(face,gx+dx,gz+dz))<sea+SEA_COARSE;
        // Outward order matters. The first wet ring sets the distance to the sea.
        if(ocean) for(double r=SEA_STEP;r<=COAST&&!coast;r+=SEA_STEP) {
            int steps=Math.max(16,(int)Math.round(r/5));
            for(int k=0;k<steps&&!coast;k++) {
                double a=2*Math.PI*k/steps+r*.017;
                var q=sampleLocal(face,x[0]+Math.cos(a)*r,z[0]+Math.sin(a)*r);
                coast=q.height()<sea-2&&wet(q)&&Math.floor(q.water())==sea;
                if(coast) seaDist=r;
            }
        }
        int cut=deepCut;
        if(deepPlan==null&&(coast||Noise.unit(h^0x63L)<SUMPS)) {
            // Under cover, and with at least thirty blocks of open passage left above the pool.
            // The whole flood under covered ground, and at least thirty blocks of open passage left above the pool.
            double from=covered+TUBE+12,to=length-30;
            if(to>from) {
                // R251: near the downstream end of the stretch that can hold a flood. Anywhere in its first three fifths, a sump took
                // 150 blocks of passage away with it on average.
                double want=from+(to-from)*.2*Noise.unit(h^0x64L);
                for(int i=1;i<n&&cut<0;i++) {
                    if(arc[i]<want) continue;
                    if(arc[i]>to) break;
                    // Somewhere the water is flat through the tube and a little way above, so the pool the roof comes down
                    // to is one level, and nothing steps inside the flood.
                    boolean flat=arc[i]-TUBE-8>arc[0];
                    for(int k=0;k<n&&flat;k++) if(arc[k]>=arc[i]-TUBE-2&&arc[k]<=arc[i]+16&&level[k]!=level[i]) flat=false;
                    // And rock over all of it. The rock sealed over a flood reaches three blocks above the pool, and a tube that
                    // dived back under the valley it came from ran beneath surface water on two sumps in 614 -- where that seal
                    // would have filled a river. The ground at a vertex is already the lowest of its centre and both flanks.
                    for(int k=0;k<n&&flat;k++) if(arc[k]>=arc[i]-TUBE-8&&arc[k]<=arc[i]+16&&hs.get(k)<level[i]+ROOF+3) flat=false;
                    for(int k=1;k<n-1&&flat;k++) {
                        if(arc[k]<arc[i]-TUBE-8||arc[k]>arc[i]+16) continue;
                        double tx=x[k+1]-x[k-1],tz=z[k+1]-z[k-1],len=Math.max(1e-9,Math.hypot(tx,tz));
                        for(int d=-8;d<=8&&flat;d+=4) if(Double.isFinite(sampleLocal(face,x[k]-tz/len*d,z[k]+tx/len*d).water())) flat=false;
                    }
                    if(flat) cut=i;
                }
            }
        }
        if(cut>=0) {
            {
                int first=0;
                while(arc[first+1]<=arc[cut]-TUBE) first++;
                double shift=arc[first];
                x=Arrays.copyOfRange(x,first,n);z=Arrays.copyOfRange(z,first,n);arc=Arrays.copyOfRange(arc,first,n);
                level=Arrays.copyOfRange(level,first,n);half=Arrays.copyOfRange(half,first,n);left=Arrays.copyOfRange(left,first,n);
                right=Arrays.copyOfRange(right,first,n);room=Arrays.copyOfRange(room,first,n);depth=Arrays.copyOfRange(depth,first,n);
                style=Arrays.copyOfRange(style,first,n);narrowHalf=Arrays.copyOfRange(narrowHalf,first,n);n-=first;
                for(int i=0;i<n;i++) arc[i]-=shift;
                length=arc[n-1];sump=arc[cut-first];
                for(int i=0;i<cut-first;i++) level[i]=level[cut-first];
                // No mouth: nothing on this river is open to the sky but its own shaft and cenotes.
                covered=Double.NEGATIVE_INFINITY;
            }
        }
        // A wide section never reaches whichever ends the river finally has: truncation at the head and the cut to a sump
        // both move an end after the sections were placed, and one river in 393 was left wide at both.
        for(int i=0;i<n;i++) if(half[i]>narrowHalf[i]) {
            double fade=Noise.smooth(Noise.clamp(Math.min(arc[i],length-arc[i])/25,0,1)),was=half[i];
            half[i]=(float)Noise.lerp(narrowHalf[i],half[i],fade);
            left[i]=(float)(half[i]+(left[i]-was));right[i]=(float)(half[i]+(right[i]-was));
        }
        // 5. Daylight. The sink shaft at the head, and now and then a collapse where the roof is thin enough to
        // have fallen in and thick enough that it was a roof -- never beside a step, so a pool it opens is flat.
        var openings=new ArrayList<Opening>();
        // The shaft never opens beside surface water: a pond or stream at the head poured into its air -- three blocks of stray
        // water on MEDIUM. The head steps back along the passage, at most thirty blocks, to dry ground, and the pool below it is
        // levelled again over its last fourteen blocks.
        int last=n-1;
        while(last>n-6&&arc[last]>(Double.isNaN(sump)?covered:sump)+DEEP_CLIMB*.25&&!dryAround(face,x[last],z[last],Noise.clamp(half[last]*1.2+1.3,1.8,3.8)*1.3+RING+4)) last--;
        if(last<n-1&&dryAround(face,x[last],z[last],Noise.clamp(half[last]*1.2+1.3,1.8,3.8)*1.3+RING+4)) {
            n=last+1;length=arc[last];
            x=Arrays.copyOf(x,n);z=Arrays.copyOf(z,n);arc=Arrays.copyOf(arc,n);level=Arrays.copyOf(level,n);
            half=Arrays.copyOf(half,n);left=Arrays.copyOf(left,n);right=Arrays.copyOf(right,n);
            room=Arrays.copyOf(room,n);depth=Arrays.copyOf(depth,n);style=Arrays.copyOf(style,n);
            for(int i=0;i<n;i++) if(arc[i]>=length-14) {for(int k=i+1;k<n;k++) level[k]=level[i];break;}
        } else last=n-1;
        openings.add(new Opening(Opening.HEAD,arc[last],x[last],z[last],Noise.clamp(half[last]*1.2+1.3,1.8,3.8),level[last],
                sampleLocal(face,x[last],z[last]).height()));
        // R243: collapses a kilometre and more apart. At 620 to 1,120 blocks, rivers twice as long as they were carried six times
        // the cenotes, 240 on LARGE against 36, and a river read as a string of pits.
        double every=1100+800*Noise.unit(h^0xE1L),next=(Double.isNaN(sump)?covered:sump+40)+200+Noise.unit(h^0xE2L)*every;
        for(int i=2;i<n-2;i++) {
            if(arc[i]<next||length-arc[i]<90) continue;
            boolean flat=true;
            for(int k=0;k<n;k++) if(Math.abs(arc[k]-arc[i])<16&&level[k]!=level[i]) {flat=false;break;}
            double ground=sampleLocal(face,x[i],z[i]).height(),roof=ground-level[i]-ceiling(room[i]);
            if(!flat||roof<5||roof>30||!dryAround(face,x[i],z[i],4.4*1.3+RING+4)) continue;
            openings.add(new Opening(Opening.CENOTE,arc[i],x[i],z[i],2.4+2.0*Noise.unit(Noise.mix(h^0xE3L^i)),level[i],ground));
            next=arc[i]+every;
        }
        if(standsOverTheTable(face,x,z,arc,level,n)) {rejected[4]++;return null;}
        if(coast&&Double.isNaN(sump)) coastalSprings++;
        Branch[] branches=branches(c,near,h,x,z,arc,level,covered,sump);
        int sourceCell=c.from();double gravel=model.transport.carried(0,sourceCell),sand=model.transport.carried(1,sourceCell);
        double silt=model.transport.carried(2,sourceCell),clay=model.transport.carried(3,sourceCell);
        double[] grain={gravel,sand,silt,clay};int dominant=0;
        for(int i=1;i<grain.length;i++)if(grain[i]>grain[dominant])dominant=i;
        var supply=new SedimentSupply(model.drainage.sediment(sourceCell),RiverNetwork.load(model.drainage,sourceCell),
                gravel,sand,silt,clay,new Sediment[]{Sediment.GRAVEL,Sediment.SAND,Sediment.SILT,Sediment.CLAY}[dominant]);
        var headBudget=headBudget(deepTrace,arc,level,covered);
        return new River(face,c.hash(),x,z,arc,level,half,left,right,room,depth,style,covered,grade,sump,
                model.drainage.accumulation(sourceCell),sourceCell,supply,headBudget,mouthLevel,seaDist,
                openings.toArray(Opening[]::new),branches);
    }

    /** A real non-main child at an upstream drainage fork. */
    private record Feed(int cell,int receivingCell,double flow,double mainFlow,int order,int forkDepth) {}
    private record Recharge(int cell,double x,double z,double distance) {}
    private record CellDepth(int cell,int depth) {}
    private record PlanNode(int gx,int gz,double distance,double score) {}
    /** Side passages are supplied by the same routed catchment as the surface reach at the resurgence. The greatest
     *  direct contributor is the continuation represented by the trunk; other contributors can join it underground. */
    private Branch[] branches(Candidate c,List<Candidate> near,long riverHash,double[] trunkX,double[] trunkZ,double[] trunkS,
                              int[] trunkLevel,double covered,double sump) {
        branchGates[BG_RIVERS].increment();var feeds=forkFeeds(c);branchGates[BG_FEEDS].add(feeds.size());
        if(feeds.isEmpty()) {branchGates[BG_NO_FEED].increment();return new Branch[0];}
        double first=Math.max(Math.max(covered+42,Double.isNaN(sump)?0:sump+42),trunkS[trunkS.length-1]*.18);
        double last=trunkS[trunkS.length-1]-66;
        if(last-first<36) {branchGates[BG_NO_SLOT].increment();return new Branch[0];}
        var out=new ArrayList<Branch>();int attempts=0;
        for(Feed feed:feeds) {
            if(out.size()>=MAX_BRANCHES||attempts>=BRANCH_ATTEMPTS) break;
            // A contributor carrying only local sheet wash does not cut a separately traversable conduit.
            if(feed.flow()<Math.max(.12,feed.mainFlow()*.025)) {branchGates[BG_LOW_FLOW].increment();continue;}
            attempts++;branchGates[BG_ATTEMPTS].increment();
            long hash=Noise.mix(riverHash^0xB4A6C7D8E9F0123L^(long)feed.cell()*0x9E3779B97F4A7C15L);
            double slot=(last-first)/MAX_BRANCHES;
            int slotIndex=(attempts-1)%MAX_BRANCHES;
            double at=first+(slotIndex+.2+.6*Noise.unit(hash^0x31L))*slot;
            int junction=flatJunction(trunkS,trunkLevel,at,first,last);
            if(junction<0) {branchGates[BG_NO_JUNCTION].increment();continue;}
            Branch branch=branch(c,near,feed,hash,junction,trunkX,trunkZ,trunkS,trunkLevel,out);
            if(branch!=null) {out.add(branch);branchGates[BG_ACCEPTED].increment();}
        }
        return out.toArray(Branch[]::new);
    }

    /** Walks the strongest upstream stem and records only real side children at real D8 forks. */
    private List<Feed> forkFeeds(Candidate owner) {
        var out=new ArrayList<Feed>();var stemSeen=new HashSet<Integer>();var contributors=new HashSet<Integer>();
        int receiving=owner.from();
        for(int depth=0;depth<BRANCH_FORK_STEPS&&receiving>=0&&grid.face(receiving)==owner.face()&&stemSeen.add(receiving);depth++) {
            var children=upstream(receiving,owner.face());if(children.isEmpty()) break;
            children.sort(Comparator.comparingDouble((Integer cell)->model.drainage.accumulation(cell)).reversed().thenComparingInt(Integer::intValue));
            int main=children.getFirst();double mainFlow=model.drainage.accumulation(main);
            for(int i=1;i<children.size();i++) {
                int cell=children.get(i);if(!contributors.add(cell)) continue;
                out.add(new Feed(cell,receiving,model.drainage.accumulation(cell),mainFlow,model.drainage.order(cell),depth));
            }
            receiving=main;
        }
        out.sort(Comparator.comparingDouble(Feed::flow).reversed().thenComparingInt(Feed::forkDepth).thenComparingInt(Feed::cell));
        return out;
    }

    private List<Integer> upstream(int receiving,int face) {
        var out=new ArrayList<Integer>();var seen=new HashSet<Integer>();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;int child=grid.neighbor(receiving,dx,dz);
            if(child!=receiving&&seen.add(child)&&grid.face(child)==face&&model.drainage.downstream(child)==receiving) out.add(child);
        }
        return out;
    }
    private static int nearestVertex(double[] arc,double at) {
        int lo=0,hi=arc.length-1;while(hi-lo>1) {int mid=(lo+hi)>>>1;if(arc[mid]<at) lo=mid;else hi=mid;}
        return at-arc[lo]<=arc[hi]-at?lo:hi;
    }
    /** Confluences occupy a common flat pool. A rimstone step remains a real hydraulic boundary rather than being
     *  erased by a branch joining on top of it. */
    private static int flatJunction(double[] arc,int[] level,double at,double first,double last) {
        int centre=nearestVertex(arc,at),reach=(int)Math.ceil(48/STEP);
        for(int d=0;d<=reach;d++) for(int sign:d==0?new int[]{1}:new int[]{-1,1}) {
            int j=centre+sign*d;if(j<=0||j>=arc.length-1||arc[j]<first||arc[j]>last) continue;boolean flat=true;
            for(int k=0;k<arc.length&&flat;k++) if(Math.abs(arc[k]-arc[j])<=24&&level[k]!=level[j]) flat=false;
            if(flat) return j;
        }
        return -1;
    }
    /** A bounded guide around real host, surface and ownership obstacles. The six-block walker below smooths this
     *  lattice route under its original curvature limit and still has to pass every physical gate itself. */
    private List<double[]> branchPlan(int face,double x0,double z0,int base,Recharge recharge,Candidate owner,
                                      List<Candidate> near,int junction,double[] trunkX,double[] trunkZ,double[] trunkS,
                                      List<Branch> made,double trunkHeading) {
        int limit=(int)Math.ceil(BRANCH_MAX/BRANCH_PLAN_STEP);int[][] directions={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
        var order=Comparator.comparingDouble(PlanNode::score).thenComparingDouble(PlanNode::distance)
                .thenComparingInt(PlanNode::gx).thenComparingInt(PlanNode::gz);
        var open=new PriorityQueue<PlanNode>(order);var best=new HashMap<Long,Double>();var parent=new HashMap<Long,Long>();
        long start=planKey(0,0);best.put(start,0.0);open.add(new PlanNode(0,0,0,Math.hypot(recharge.x()-x0,recharge.z()-z0)));
        long goal=Long.MIN_VALUE;int expanded=0;
        while(!open.isEmpty()&&expanded++<BRANCH_PLAN_NODES) {
            PlanNode node=open.remove();long key=planKey(node.gx,node.gz);
            if(node.distance()>best.getOrDefault(key,Double.POSITIVE_INFINITY)+1e-9) continue;
            double x=x0+node.gx*BRANCH_PLAN_STEP,z=z0+node.gz*BRANCH_PLAN_STEP;
            double finish=Math.hypot(recharge.x()-x,recharge.z()-z);
            if(finish<=BRANCH_PLAN_STEP*1.5&&node.distance()+finish<=BRANCH_MAX
                    &&branchEdge(face,x,z,recharge.x(),recharge.z(),base,node.distance(),owner,near,junction,trunkX,trunkZ,trunkS,made)) {
                goal=key;break;
            }
            for(int[] d:directions) {
                int gx=node.gx+d[0],gz=node.gz+d[1];if(Math.abs(gx)>limit||Math.abs(gz)>limit) continue;
                double nx=x0+gx*BRANCH_PLAN_STEP,nz=z0+gz*BRANCH_PLAN_STEP,move=Math.hypot(nx-x,nz-z),distance=node.distance()+move;
                if(distance>BRANCH_MAX) continue;double heading=Math.atan2(nz-z,nx-x);
                if(key==start&&Math.abs(wrapAngle(heading-trunkHeading))<.72) continue;
                // A route that cannot improve this node loses even if every rock,
                // water and ownership check passes. Keep the existing tie tolerance.
                long next=planKey(gx,gz);if(distance+1e-9>=best.getOrDefault(next,Double.POSITIVE_INFINITY)) continue;
                if(!branchEdge(face,x,z,nx,nz,base,node.distance(),owner,near,junction,trunkX,trunkZ,trunkS,made)) continue;
                best.put(next,distance);parent.put(next,key);
                open.add(new PlanNode(gx,gz,distance,distance+Math.hypot(recharge.x()-nx,recharge.z()-nz)));
            }
        }
        if(goal==Long.MIN_VALUE) return null;
        var reversed=new ArrayList<double[]>();long at=goal;
        while(at!=start) {int gx=(int)(at>>32),gz=(int)at;reversed.add(new double[]{x0+gx*BRANCH_PLAN_STEP,z0+gz*BRANCH_PLAN_STEP});at=parent.get(at);}
        reversed.add(new double[]{x0,z0});Collections.reverse(reversed);reversed.add(new double[]{recharge.x(),recharge.z()});
        // Remove lattice stair steps wherever the same gates prove a longer straight corridor. This leaves the walker
        // broad bends to follow rather than a sequence of forty-five-degree corners.
        var plan=new ArrayList<double[]>();plan.add(reversed.getFirst());int from=0;double arc=0;
        while(from<reversed.size()-1) {
            int chosen=from+1;
            for(int j=reversed.size()-1;j>from;j--) {
                double[] a=reversed.get(from),b=reversed.get(j);double length=Math.hypot(b[0]-a[0],b[1]-a[1]);
                if(arc+length>BRANCH_MAX) continue;
                if(from==0&&Math.abs(wrapAngle(Math.atan2(b[1]-a[1],b[0]-a[0])-trunkHeading))<.72) continue;
                if(branchEdge(face,a[0],a[1],b[0],b[1],base,arc,owner,near,junction,trunkX,trunkZ,trunkS,made)) {chosen=j;break;}
            }
            double[] a=reversed.get(from),b=reversed.get(chosen);arc+=Math.hypot(b[0]-a[0],b[1]-a[1]);plan.add(b);from=chosen;
        }
        return plan.size()>1&&arc<=BRANCH_MAX?plan:null;
    }

    private boolean branchEdge(int face,double x0,double z0,double x1,double z1,int base,double startArc,Candidate owner,
                               List<Candidate> near,int junction,double[] trunkX,double[] trunkZ,double[] trunkS,List<Branch> made) {
        double length=Math.hypot(x1-x0,z1-z0);if(length<1e-9) return true;double heading=Math.atan2(z1-z0,x1-x0);
        int steps=(int)Math.ceil(length/STEP);
        for(int k=1;k<=steps;k++) {
            double t=(double)k/steps,x=Noise.lerp(x0,x1,t),z=Noise.lerp(z0,z1,t);
            if(branchGate(face,x,z,base,heading,startArc+length*t,owner,near,junction,trunkX,trunkZ,trunkS,made)>=0) return false;
        }
        return true;
    }

    /** Returns a diagnostic gate, or -1 where this point is physically available to the branch. */
    private int branchGate(int face,double x,double z,int base,double heading,double arc,Candidate owner,List<Candidate> near,
                           int junction,double[] trunkX,double[] trunkZ,double[] trunkS,List<Branch> made) {
        if(!insideMargin(x,z)) return BG_WALK_EDGE;
        if(!soluble(face,x,z)||!soluble(unit(face,x,z,base+1))) return BG_WALK_HOST;
        double own=Math.hypot(x-owner.x(),z-owner.z());
        for(var other:near) if(other!=owner&&Math.hypot(x-other.x(),z-other.z())<own+CLEAR) return BG_WALK_OWNERSHIP;
        var q=sampleLocal(face,x,z);
        if(wet(q)||q.height()<base+ROOF+ceiling(3.2)||q.channelDistance()<1.8) return BG_WALK_SURFACE;
        double sideX=-Math.sin(heading)*7,sideZ=Math.cos(heading)*7;
        var left=sampleLocal(face,x+sideX,z+sideZ);var right=sampleLocal(face,x-sideX,z-sideZ);
        if(wet(left)||wet(right)||left.channelDistance()<1.3||right.channelDistance()<1.3) return BG_WALK_BANKS;
        if(arc>BRANCH_FLAT&&nearTrunk(x,z,junction,trunkX,trunkZ,trunkS)) return BG_WALK_TRUNK;
        for(var branch:made) for(int i=0;i<branch.x.length;i+=2) if(Math.hypot(x-branch.x[i],z-branch.z[i])<14) return BG_WALK_BRANCH;
        return -1;
    }

    private static long planKey(int x,int z) {return (long)x<<32^(z&0xffffffffL);}

    private Branch branch(Candidate owner,List<Candidate> near,Feed feed,long hash,int junction,double[] trunkX,double[] trunkZ,
                          double[] trunkS,int[] trunkLevel,List<Branch> made) {
        int face=owner.face();double x0=trunkX[junction],z0=trunkZ[junction],base=levelAt(trunkS,trunkLevel,trunkS[junction]);
        Recharge recharge=recharge(face,x0,z0,(int)base,feed,hash);
        if(recharge==null) {branchGates[BG_NO_RECHARGE].increment();return null;}
        double tx=trunkX[Math.min(trunkX.length-1,junction+1)]-trunkX[Math.max(0,junction-1)];
        double tz=trunkZ[Math.min(trunkZ.length-1,junction+1)]-trunkZ[Math.max(0,junction-1)];
        double trunkHeading=Math.atan2(tz,tx);
        List<double[]> plan=branchPlan(face,x0,z0,(int)base,recharge,owner,near,junction,trunkX,trunkZ,trunkS,made,trunkHeading);
        if(plan==null) {branchGates[BG_NO_PATH].increment();return null;}
        int waypoint=1;double heading=Math.atan2(plan.get(1)[1]-z0,plan.get(1)[0]-x0);
        var xs=new ArrayList<Double>();var zs=new ArrayList<Double>();var ground=new ArrayList<Double>();
        xs.add(x0);zs.add(z0);ground.add(sampleLocal(face,x0,z0).height());double s=0,cx=x0,cz=z0;
        boolean reached=false;int walkGate=BG_WALK_TARGET;
        while(s<BRANCH_MAX) {
            double[] target=plan.get(waypoint);double remaining=Math.hypot(target[0]-cx,target[1]-cz);
            if(waypoint<plan.size()-1&&remaining<=STEP) {waypoint++;continue;}
            if(remaining<1e-6) {reached=true;break;}
            double direct=Math.atan2(target[1]-cz,target[0]-cx),turn=wrapAngle(direct-heading);
            heading+=Noise.clamp(turn,-.12,.12);
            double step=Math.min(STEP,remaining);
            boolean finish=waypoint==plan.size()-1&&remaining<=STEP&&Math.abs(turn)<=.12;
            double nx=finish?target[0]:cx+step*Math.cos(heading),nz=finish?target[1]:cz+step*Math.sin(heading);
            int gate=branchGate(face,nx,nz,(int)base,heading,s+step,owner,near,junction,trunkX,trunkZ,trunkS,made);
            // A clear step returns -1. Keep the target-failure reason when the length budget expires;
            // the sentinel is not an index into the diagnostic counters.
            if(gate>=0) {walkGate=gate;break;}
            var q=sampleLocal(face,nx,nz);double sideX=-Math.sin(heading)*7,sideZ=Math.cos(heading)*7;
            var left=sampleLocal(face,nx+sideX,nz+sideZ);var right=sampleLocal(face,nx-sideX,nz-sideZ);
            s+=step;cx=nx;cz=nz;xs.add(nx);zs.add(nz);ground.add(Math.min(q.height(),Math.min(left.height(),right.height())));
            if(finish) {reached=true;break;}
        }
        int headCell=drainageCell(face,xs.getLast(),zs.getLast());int n=xs.size();
        if(!reached||n<11) {branchGates[BG_WALK].increment();branchGates[walkGate].increment();return null;}
        if(headCell!=recharge.cell()||!drainsThrough(headCell,feed.cell())) {branchGates[BG_LINEAGE].increment();return null;}
        double[] x=new double[n],z=new double[n],arc=new double[n];
        for(int i=0;i<n;i++) {x[i]=xs.get(i);z[i]=zs.get(i);if(i>0) arc[i]=arc[i-1]+Math.hypot(x[i]-x[i-1],z[i]-z[i-1]);}
        double width=Noise.clamp(.72+.28*Math.log1p(feed.flow())+.12*feed.order(),.8,2.7);
        float[] half=new float[n],left=new float[n],right=new float[n],room=new float[n],depth=new float[n],style=new float[n];
        int[] level=new int[n];level[0]=(int)base;double climb=Noise.clamp(.012+.006*feed.order()+.006*Math.log1p(feed.flow()),.014,.055);
        int valid=n;
        for(int i=0;i<n;i++) {
            double taper=i==0?1:Noise.smooth(Noise.clamp(arc[i]/12,0,1));
            double wander=.82+.28*Noise.clamp(.5+Noise.value(hash^0x41L,arc[i]/43,.5,.5),0,1);
            half[i]=(float)Math.max(.75,width*wander*(.78+.22*taper));
            left[i]=(float)(half[i]+.8+1.1*Noise.unit(Noise.mix(hash^0x42L^i)));
            right[i]=(float)(half[i]+.8+1.1*Noise.unit(Noise.mix(hash^0x43L^i)));
            room[i]=(float)Noise.clamp(3.2+1.2*feed.order()+1.2*Noise.value(hash^0x44L,arc[i]/55,.5,.5),3.2,9);
            depth[i]=(float)Noise.clamp(1+.25*half[i],1,2.4);style[i]=(float)Noise.clamp(Noise.value(hash^0x45L,arc[i]/80,.5,.5),-.7,.7);
            if(i>0) {
                int desired=(int)base+(int)Math.floor(Math.max(0,arc[i]-BRANCH_FLAT)*climb);
                int cap=(int)Math.floor(ground.get(i)-ceiling(room[i])-ROOF);
                if(cap<level[i-1]) {valid=i;break;}
                level[i]=Math.max(level[i-1],Math.min(desired,cap));
            }
        }
        // The daylight head is the recharge point proved above. Truncating at a low roof would turn an earlier,
        // merely convenient vertex into a nominal head with no physical catchment connection.
        if(valid<n) {branchGates[BG_ROOF].increment();return null;}
        double radius=Noise.clamp(1.55+half[n-1]*.55,1.8,3.4);
        if(!dryAround(face,x[n-1],z[n-1],radius*1.3+RING+4)) {branchGates[BG_DRY_HEAD].increment();return null;}
        for(int i=0;i<n;i++) if(!soluble(unit(face,x[i],z[i],level[i]+1))) {branchGates[BG_HOST].increment();return null;}
        if(branchStandsOverTheTable(face,x,z,arc,level,n,trunkS[junction])) {branchGates[BG_TABLE].increment();return null;}
        var head=new Opening(Opening.HEAD,arc[n-1],x[n-1],z[n-1],radius,level[n-1],sampleLocal(face,x[n-1],z[n-1]).height());
        return new Branch(feed.cell(),feed.receivingCell(),recharge.cell(),feed.flow(),hash,trunkS[junction],
                x,z,arc,level,half,left,right,room,depth,style,new Opening[]{head});
    }
    /** A recharge point is a real cell in this contributor's upstream tree. Points are tried inside bounded upstream
     *  cells rather than merely pointing the passage in the contributor's compass direction. */
    private Recharge recharge(int face,double x0,double z0,int base,Feed feed,long hash) {
        double desired=Noise.clamp(72+34*feed.order()+30*Math.log1p(feed.flow()),BRANCH_MIN,BRANCH_MAX-12)
                *(.82+.18*Noise.unit(hash^0x32L));
        var queue=new ArrayDeque<CellDepth>();var seen=new HashSet<Integer>();queue.add(new CellDepth(feed.cell(),0));seen.add(feed.cell());
        Recharge best=null;double bestScore=Double.POSITIVE_INFINITY;int visited=0;double cw=model.config.cellWidth();
        while(!queue.isEmpty()&&visited++<192) {
            CellDepth here=queue.remove();int cell=here.cell();
            if(grid.face(cell)==face) {
                double cx=(grid.x(cell)+.5)*cw,cz=(grid.z(cell)+.5)*cw;
                for(int k=0;k<RECHARGE_OFFSETS.length;k++) {
                    double px=cx+RECHARGE_OFFSETS[k][0]*cw,pz=cz+RECHARGE_OFFSETS[k][1]*cw;
                    double distance=Math.hypot(px-x0,pz-z0);if(distance<BRANCH_MIN||distance>BRANCH_MAX-12||!insideMargin(px,pz)) continue;
                    var sample=sampleLocal(face,px,pz);
                    if(wet(sample)||sample.channelDistance()<2||sample.height()<base+ROOF+ceiling(3.2)||!soluble(face,px,pz)
                            ||!soluble(unit(face,px,pz,base+1))) continue;
                    double score=Math.abs(distance-desired)+here.depth()*1e-3+k*1e-5+cell*1e-12;
                    if(score<bestScore&&dryAround(face,px,pz,10)) {bestScore=score;best=new Recharge(cell,px,pz,distance);}
                }
            }
            if(here.depth()>=12) continue;
            var children=new ArrayList<Integer>();
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;int child=grid.neighbor(cell,dx,dz);
                if(grid.face(child)==face&&model.drainage.downstream(child)==cell&&seen.add(child)) children.add(child);
            }
            children.sort(Integer::compare);for(int child:children) queue.add(new CellDepth(child,here.depth()+1));
        }
        return best;
    }
    private int drainageCell(int face,double lx,double lz) {
        double cw=model.config.cellWidth();return grid.index(face,(int)Math.floor(lx/cw),(int)Math.floor(lz/cw));
    }
    private boolean drainsThrough(int cell,int contributor) {
        for(int steps=0;cell>=0&&steps<=grid.count;steps++,cell=model.drainage.downstream(cell)) if(cell==contributor) return true;
        return false;
    }
    private boolean branchStandsOverTheTable(int face,double[] x,double[] z,double[] arc,int[] level,int n,double trunkArc) {
        int over=0,judged=0;double worst=Double.NEGATIVE_INFINITY;
        for(int i=0;i<n&&trunkArc+arc[i]<=TABLE_REACH;i++) {
            double[] w=world(face,x[i],z[i]);judged++;double head=table.headAt(w[0],w[1]);
            double effective=head;int cell=grid.cellAt(w[0],w[1]);
            if(table.is(cell,WaterTable.PERCHED)) effective=Math.max(head,table.perchedHead(cell));
            worst=Math.max(worst,level[i]-effective);
            if(level[i]-effective>TABLE_OVER) over++;
        }
        return judged>0&&(worst>TABLE_MAX||over>TABLE_SHARE*judged);
    }
    private boolean nearTrunk(double x,double z,int junction,double[] trunkX,double[] trunkZ,double[] trunkS) {
        double join=trunkS[junction];
        for(int i=0;i<trunkX.length;i++) if(Math.abs(trunkS[i]-join)>34&&Math.hypot(x-trunkX[i],z-trunkZ[i])<16) return true;
        return false;
    }
    private static int levelAt(double[] arc,int[] level,double at) {
        int j=0;while(j+2<arc.length&&arc[j+1]<=at) j++;return at<(arc[j]+arc[j+1])*.5?level[j]:level[j+1];
    }

    // ---- Block columns ----
    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[8192];
    private static final Column NONE=new Column();
    /** The carve at one world block column, or null where no cave river reaches. Racy direct-mapped memo: the
     *  biome source asks the same column once per vertical quart, and the answer is a pure function of position. */
    public Column column(int blockX,int blockZ) {
        long k=(long)blockX<<32^(blockZ&0xFFFFFFFFL);int slot=(int)(Noise.mix(k)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE?null:held.column();
        Column c=compute(blockX,blockZ);
        recent[slot]=new Held(k,c==null?NONE:c);
        return c;
    }
    /** Raw merged carve intent for one neighbour, before its own shared-shell repair. */
    private Block rawBlock(int blockX,int blockZ,int y) {
        Column column=column(blockX,blockZ);return column==null?Block.KEEP:column.raw(y);
    }
    /** Every segment and opening that can reach a tile, from the bounded square of possible resurgence-owner tiles, clipped
     *  to the tile's own bins. The merged result makes each column one lookup after the index has been built; otherwise every
     *  column on empty ground would repeat all owner-tile lookups. Built from finished tiles only, so it is as
     *  order-independent as they are. */
    private record Index(River[] rivers,Map<Long,long[]> bins) {}
    private static final Index NO_INDEX=new Index(new River[0],Map.of());
    // A projected bin can be empty even when a nearby owner supplies a chamber.
    // Only this distinct result certifies the whole owner window was empty.
    private static final Index NO_OWNERS=new Index(new River[0],Map.of());
    // Different workers often scan different regions. Publish each key and answer
    // together. A slot collision only causes a fresh index lookup.
    private final AtomicLongArray habitatWindows=new AtomicLongArray(64);

    /** Resolve the shared river tiles before entering the feature monitors. Meanders,
     *  cascades and rooms must be discoverable within two owner tiles of every
     *  registered chunk centre, air bells within one. Deltas require a room.
     *  Use the original path when a chunk can straddle a tile or face boundary. */
    boolean mayHaveHabitat(int x,int z) {
        if(model.config.topology()!=PlanetConfig.Topology.BOUNDED||(side&31)!=0||INDEX_TILES<2) return true;
        int half=side/2;
        if(x< -half||x>=half||z< -half||z>=half) return true;
        int tx=(x+half)/TILE,tz=(z+half)/TILE;
        int slot=(tx+13*tz)&(habitatWindows.length()-1);
        long window=key(0,tx,tz)+1,last=habitatWindows.get(slot); // zero is uninitialized
        if((last>>>1)==window) return (last&1)!=0;
        boolean possible=index(0,tx,tz)!=NO_OWNERS;
        habitatWindows.set(slot,(window<<1)|(possible?1:0));
        return possible;
    }

    private final Map<Long,Index> indexes=new ConcurrentHashMap<>();
    private Index index(int face,int tx,int tz) {
        if(tx<0||tz<0||tx>=tiles||tz>=tiles) return NO_INDEX;
        long k=key(face,tx,tz);
        Index held=indexes.get(k);if(held!=null) return held;
        if(indexes.size()>1024) indexes.clear();
        var rivers=new ArrayList<River>();var bins=new HashMap<Long,long[]>();
        boolean hasOwners=false;
        int bx0=Math.floorDiv(tx*TILE,BIN),bx1=Math.floorDiv((tx+1)*TILE-1,BIN),bz0=Math.floorDiv(tz*TILE,BIN),bz1=Math.floorDiv((tz+1)*TILE-1,BIN);
        // An owner with no raw resurgence cannot produce a river. Resolve just the
        // owner square first, in parallel on cold visits. Empty owners never need
        // their three-tile steering/separation halo here. Do not put them in built:
        // prepared() requires every published owner to have its entire halo.
        int width=2*INDEX_TILES+1;
        java.util.stream.IntStream.range(0,width*width).parallel().forEach(i->
                raw(face,tx+i%width-INDEX_TILES,tz+i/width-INDEX_TILES));
        for(int dz=-INDEX_TILES;dz<=INDEX_TILES;dz++) for(int dx=-INDEX_TILES;dx<=INDEX_TILES;dx++) {
            if(raw(face,tx+dx,tz+dz).isEmpty()) continue;
            Tile t=tile(face,tx+dx,tz+dz);
            if(t.rivers().length==0) continue;
            hasOwners=true;
            int[] merged=new int[t.rivers().length];Arrays.fill(merged,-1);
            // Bins in a fixed order, so the merged numbering is the same whichever thread builds it.
            for(var b:new TreeSet<>(t.bins().keySet())) {
                int bx=(int)(b>>32),bz=(int)(long)b;
                if(bx<bx0||bx>bx1||bz<bz0||bz>bz1) continue;
                for(long entry:t.bins().get(b)) {
                    int ri=(int)(entry>>>32);
                    if(merged[ri]<0) {merged[ri]=rivers.size();rivers.add(t.rivers()[ri]);}
                    long mine=(long)merged[ri]<<32|(entry&0xFFFFFFFFL);
                    bins.merge(b,new long[]{mine},(a,c)->{var m=Arrays.copyOf(a,a.length+1);m[a.length]=c[0];return m;});
                }
            }
        }
        var index=!hasOwners?NO_OWNERS:rivers.isEmpty()?NO_INDEX:new Index(rivers.toArray(River[]::new),bins);
        var raced=indexes.putIfAbsent(k,index);
        return raced!=null?raced:index;
    }
    private record CourseKey(River river,int path) {}
    private record Projection(River river,Course course,int path,int segment,double distance) {}
    private record OpeningHit(Opening opening,double distance) {}
    private static Course course(River river,int path) {return path==0?river.course:river.branches[path-1].course;}
    private Column compute(int blockX,int blockZ) {
        int face=0;double lx,lz;
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {
            double[] p=local(blockX,blockZ);if(p==null) return null;
            face=(int)p[0];lx=p[1];lz=p[2];
        } else {
            lx=blockX+side*.5;lz=blockZ+side*.5;
            if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {lx-=side*Math.floor(lx/side);lz-=side*Math.floor(lz/side);}
            else if(lx<0||lz<0||lx>=side||lz>=side) return null;
        }
        Index index=index(face,(int)Math.floor(lx/TILE),(int)Math.floor(lz/TILE));
        if(index.rivers().length==0) return null;
        long[] entries=index.bins().get(bin((int)Math.floor(lx/BIN),(int)Math.floor(lz/BIN)));
        if(entries==null) return null;
        var projections=new HashMap<CourseKey,Projection>();var openings=new HashMap<CourseKey,OpeningHit>();
        River bestRiver=null;double bestDist=Double.POSITIVE_INFINITY;
        for(long e:entries) {
            River r=index.rivers()[(int)(e>>>32)];int ref=(int)e,kind=ref&REF_KIND;
            if(kind==REF_OPENING) {
                int path=refPath(ref),item=refItem(ref);CourseKey key=new CourseKey(r,path);Course c=course(r,path);
                var o=c.openings[item];double d=Math.hypot(lx-o.x(),lz-o.z());
                var old=openings.get(key);if(old==null||d<old.distance()) openings.put(key,new OpeningHit(o,d));
                if(d<bestDist) {bestDist=d;bestRiver=r;}
                continue;
            }
            int path=kind==REF_BRANCH?refPath(ref)+1:0,seg=kind==REF_BRANCH?refItem(ref):ref;
            Course c=course(r,path);double[] xs=c.x,zs=c.z;
            double ax=xs[seg],az=zs[seg],vx=xs[seg+1]-ax,vz=zs[seg+1]-az;
            double t0=Noise.clamp(((lx-ax)*vx+(lz-az)*vz)/(vx*vx+vz*vz),0,1);
            double d=Math.hypot(lx-ax-vx*t0,lz-az-vz*t0);
            CourseKey key=new CourseKey(r,path);var old=projections.get(key);
            if(old==null||d<old.distance()) projections.put(key,new Projection(r,c,path,seg,d));
            if(d<bestDist) {bestDist=d;bestRiver=r;}
        }
        if(bestRiver==null) return null;
        // Other cave rivers remain Voronoi-separated. Within the selected feature, retain every trunk or tributary
        // projection that reaches this column: their interiors are unioned below, so a confluence cannot grow a wall.
        for(var entry:openings.entrySet()) if(entry.getKey().river()==bestRiver&&!projections.containsKey(entry.getKey())) {
            Course c=course(bestRiver,entry.getKey().path());int seg=segment(c,entry.getValue().opening().s());
            projections.put(entry.getKey(),new Projection(bestRiver,c,entry.getKey().path(),seg,entry.getValue().distance()));
        }
        var sample=model.column(blockX,blockZ);var parts=new ArrayList<Column>();var selected=new ArrayList<>(projections.entrySet());
        selected.sort(Comparator.comparingInt((Map.Entry<CourseKey,Projection> entry)->entry.getKey().path()));
        for(var entry:selected) {
            if(entry.getKey().river()!=bestRiver) continue;
            OpeningHit hit=openings.get(entry.getKey());
            Column part=columnFor(entry.getValue(),face,lx,lz,hit==null?null:hit.opening(),hit==null?Double.POSITIVE_INFINITY:hit.distance(),sample,blockX,blockZ);
            if(part!=null) parts.add(part);
        }
        if(parts.isEmpty()) return null;
        return parts.size()==1?parts.getFirst():new Column(parts.toArray(Column[]::new));
    }
    private Column columnFor(Projection projection,int face,double lx,double lz,Opening opening,double openingDist,
                             PlanetModel.Sample sample,int blockX,int blockZ) {
        River r=projection.river();Course c=projection.course();int seg=projection.segment();double[] xs=c.x,zs=c.z,arc=c.s;
        double ax=xs[seg],az=zs[seg],vx=xs[seg+1]-ax,vz=zs[seg+1]-az,len=Math.max(1e-9,Math.hypot(vx,vz));
        double t=((lx-ax)*vx+(lz-az)*vz)/(len*len),tc=Noise.clamp(t,0,1);
        double s=arc[seg]+tc*(arc[seg+1]-arc[seg]);
        double d=(vx*(lz-az)-vz*(lx-ax))/len;
        if(tc!=t) d=Math.copySign(Math.hypot(lx-ax-vx*tc,lz-az-vz*tc),d==0?1:d);
        // Past either end the section is pinched off over a couple of blocks instead of rounding into a disc.
        double over=seg==0&&t<0?-t*len:seg==xs.length-2&&t>1?(t-1)*len:0;
        double taper=Noise.clamp(1-over/2.5,0,1);
        double sideHalf=(d<0?interp(c,c.left,s):interp(c,c.right,s))*taper;
        double openingReach=opening==null?-1:opening.radius()*1.3+RING+8;
        if(Math.abs(d)>sideHalf+RING+6&&openingDist>openingReach) return null;
        // Past the containment ring only an open cut or a thin roof beside one carves anything, so any other column
        // there is answered here without building its section: it was 237 columns in every chunk a river crosses.
        if(Math.abs(d)>sideHalf+RING+1.5&&openingDist>openingReach) {
            double ceiling=levelAt(c,s+CHAMBER)+ceiling(interp(c,c.room,s));
            if(wet(sample)||sample.height()-ceiling>=THIN+4) return null;
        }
        return new Column(this,r,c,face,lx,lz,s,d,taper,opening,openingDist,sample,blockX,blockZ);
    }
    /** How the carve treats one block column. Everything y-independent is resolved once here. */
    public static final class Column {
        /** R292's hook. Whether this column stands in one of the river's STILL bodies of water rather than in its
         *  running channel: a head pool or a cenote pool (an {@link Opening}), or the flooded sump below a sump's
         *  waterline. The cave olm lies in standing water and nowhere else, and "standing" is a fact about the
         *  hydrology the river already knows and nothing outside it could work out. */
        public boolean pool() {
            if(parts!=null) {for(var part:parts) if(part.pool()&&water(at(part.level))) return true;return false;}
            return opening!=null&&rho<pool&&water(at(level));
        }
        /** Still water of any kind here: a pool, or the closed body below a sump. */
        public boolean still() {
            if(parts!=null) {
                for(var part:parts) {
                    if(part.opening!=null&&part.rho<part.pool&&water(at(part.level))) return true;
                    if(part.wet&&part.flooded&&water(at(part.level-part.dive))) return true;
                }
                return false;
            }
            return pool()||wet&&flooded&&water(at(level-dive));
        }
        private static boolean water(Block block) {return block==Block.WATER||block==Block.FALLING;}
        public final River river;
        public final double s,d,lx,lz,taper;
        public final int level,upper,vault;
        final int lip;
        public final boolean rim,notch,skip,open,wet,flooded;
        public final int dive;public final double tube,hood;
        public final double half,side,room,depth,style,surface,entrance;
        public final int bed,floor,bottom,top;
        /** Stable identity of the trunk or tributary course represented by the scalar geometry fields. */
        public final long courseId;
        final Block bedBlock;
        final long noise;
        final Opening opening;final double rho,pool;final int poolBed;
        final CaveRivers owner;final Course course;final boolean ledgeHost;
        final Column[] parts;
        final int blockX,blockZ;
        public final int minY,maxY;
        private Column() {river=null;s=d=lx=lz=taper=half=side=room=depth=style=surface=entrance=rho=pool=0;level=upper=vault=lip=bed=floor=bottom=top=poolBed=minY=maxY=0;
            rim=notch=skip=open=wet=flooded=ledgeHost=false;dive=0;tube=hood=0;bedBlock=Block.KEEP;noise=0;opening=null;owner=null;course=null;parts=null;
            blockX=blockZ=0;courseId=0;}
        Column(CaveRivers owner,River r,Course course,int face,double lx,double lz,double s,double d,double taper,Opening opening,double rho,PlanetModel.Sample sample,int blockX,int blockZ) {
            this.owner=owner;this.course=course;river=r;this.lx=lx;this.lz=lz;this.s=s;this.d=d;this.taper=taper;this.opening=opening;this.rho=rho;
            this.blockX=blockX;this.blockZ=blockZ;courseId=course.hash;parts=null;noise=Noise.mix(owner.seed^course.hash^0x6A09E667F3BCC909L);
            // Only a column the generator actually fills with water is the surface river's. The model reports a finite water
            // plane on the rim of a channel whose ground stands above it, and skipping those left a one-block wall of bank
            // between four resurgences in two thousand and the river they were graded to.
            surface=sample.height();skip=wet(sample);
            int j=segment(course,s);double[] arcs=course.s;int[] levels=course.level;double mid=(arcs[j]+arcs[j+1])*.5;
            level=levelAt(course,s);
            boolean rising=levels[j+1]>levels[j];
            rim=rising&&s>=mid-RIM&&s<mid;
            upper=rim?levels[j+1]:level;
            // The roof over the foot of a fall is lifted to the pool above it for the last CHAMBER blocks, so the fall
            // drops into a room rather than pouring out of a hole in the wall: the ceiling was otherwise set by the
            // lower pool, and below an eleven-block fall it sat under the water it was meant to show.
            vault=levelAt(course,s+CHAMBER);
            double dd=Math.abs(d);
            // Never under .75 away from a tip: a one-block stream running diagonally is only 4-connected if every column
            // corner within .71 of its centreline is wet, and water joined only at corners reads as a broken trickle.
            half=Math.max(.75,interp(course,course.half,s)*(1+.12*Noise.value(noise^0x11L,lx/6.3,.5,lz/6.3)))*taper;
            side=Math.max(half+.5,(d<0?interp(course,course.left,s):interp(course,course.right,s))*taper);
            room=interp(course,course.room,s);depth=interp(course,course.depth,s);style=interp(course,course.style,s);
            // R198, the sump. Upstream of it the roof comes down to the water over the last dozen blocks of arc, so the
            // passage ends at a pool whose far side is rock at the waterline. Downstream of it nothing is air: the channel
            // dives below that pool at DIVE blocks per block and narrows toward the tube's end, walled, floored and roofed
            // in sealed rock, so the flood is a closed body a player can swim into and not out of the far end of.
            double sump=course.sump;flooded=!Double.isNaN(sump)&&s<sump;
            hood=Double.isNaN(sump)?1:Noise.smooth(Noise.clamp((s-sump-3)/10,0,1));
            dive=flooded?(int)Math.floor((sump-s)*DIVE):0;
            tube=flooded?Math.max(.75,interp(course,course.half,s)*(.5+.5*Noise.clamp(s/sump,0,1))*(1+.12*Noise.value(noise^0x11L,lx/6.3,.5,lz/6.3)))*taper:0;
            // At the mouth a surface river can stand higher beside this column than the level the resurgence was graded to:
            // a steep reach climbs a block every few along its bank, and the cut is several blocks wide. That column is a
            // lip up to the higher water, or the river pours back into the cave -- measured on SMALL at seed 847 as river
            // water at 89 and 90 against a resurgence at 87.
            int lip=Integer.MIN_VALUE+1;
            if(s<course.covered+6) for(int k=0;k<4;k++) {
                var n=owner.model.column(blockX+(k==0?1:k==1?-1:0),blockZ+(k==2?1:k==3?-1:0));
                if(wet(n)) lip=Math.max(lip,(int)Math.floor(n.water()));
            }
            this.lip=lip;
            wet=flooded?dd<tube:dd<half&&lip<=level;
            // A one-block rise still needs a narrow overflow through the rim. Treating only rises of two or more as
            // notches made the whole three-block approach to a +1 step solid RIM/SEAL, disconnecting the source-water
            // component on both sides. The bank around this central strip remains a sealed rim.
            notch=rim&&wet&&upper>level&&dd<Math.max(.8,half*.35);
            double across=flooded?tube:half;
            int bedDepth=wet?Math.max(1,(int)Math.round(depth*Math.sqrt(Math.max(0,1-dd*dd/(across*across)))+.3)):0;
            double slope=.35+.3*Noise.clamp(.5+Noise.value(noise^0x12L,lx/9.1,.5,lz/9.1),0,1);
            int f=wet?level-bedDepth:level+(int)Math.floor(Math.max(0,dd-half)*slope);
            if(rim&&!notch) f=Math.max(f,upper);
            if(lip>level) f=Math.max(f,lip);
            floor=f;bed=level-bedDepth-dive;
            // Sealed down to the deeper of this pool and the one below the nearest step: beside a fall the upper pool's bank
            // is the wall of the plunge pool, and sealing it only to its own bed left a six-block fall's pool against
            // open rock -- one of twelve leaks in 1.45 million source blocks on LARGE.
            bottom=Math.min(level,levelAt(course,s-RIM-3))-(int)Math.ceil(Math.max(depth,interp(course,course.depth,s-RIM-3)))-2;
            double clay=Noise.value(noise^0x13L,lx/7.7,.5,lz/7.7);
            bedBlock=!wet?Block.SEAL:rim&&!notch?Block.RIM:clay>.28?Block.CLAY:clay<-.42?Block.GRAVEL:Block.SEAL;
            // Open to the sky where the roof over this column would be thinner than a slab can honestly be:
            // the mouth, and the odd window where a hillside dips. Never beside a surface river past the mouth,
            // or the window would drain that river into the cave.
            double ceiling=vault+ceiling(room);
            // R243: at the mouth a roof down to two blocks is left standing as an arch, rather than cut open at three.
            open=!skip&&!flooded&&surface-ceiling<(s<course.covered+6?THIN-1:THIN)&&(s<course.covered+6||sample.channelDistance()>=3);
            double pr=-1;int pb=Integer.MAX_VALUE;
            if(opening!=null) {
                pr=opening.radius()*(1+.18*Noise.value(noise^0x14L,lx/5.3,.5,lz/5.3))+.5;
                if(rho<pr) pb=opening.level()-2-(int)Math.floor(2.2*(1-rho/pr));
            }
            pool=pr;poolBed=pb;
            entrance=open||opening!=null&&rho<pr+1?0:CaveRivers.entrance(course,s);
            ledgeHost=course.ledgeAt(s)&&soluble(owner.unit(face,lx,lz,level+1))&&soluble(owner.unit(face,lx,lz,level+2));
            // A roof within a few blocks of opening is the side wall of the cut next to it, so its drying band runs to the
            // ground: an aquifer pocket in that roof otherwise pours straight into the mouth beside it.
            // The drying band over the roof reaches a few blocks of arc past the end of a plunge chamber: the chamber's roof is
            // lifted to the pool above for CHAMBER blocks and then drops, and a band dropping with it at the same arc length left
            // an aquifer pocket over the lower roof against the chamber's air beside it -- eighteen blocks of stray water on
            // MEDIUM once deep rivers brought falls of five to ten blocks.
            double dried=Math.max(ceiling,levelAt(course,s+CHAMBER+RING+1)+ceiling(room));
            top=(int)Math.ceil(Math.max(dried+2,open||surface-ceiling<THIN+4?surface+4:0));
            int lowest=Math.min(Math.min(wet?bed-2:floor-2,bottom),pb==Integer.MAX_VALUE?Integer.MAX_VALUE:pb-2);
            int highest=top;
            if(opening!=null&&rho<pr+RING+opening.radius()*1.3+8) {highest=Math.max(highest,(int)Math.ceil(Math.max(surface,opening.surface()))+4);lowest=Math.min(lowest,opening.level()-6);}
            if(flooded) {lowest=level-dive-(int)Math.ceil(depth)-6;highest=level+4;}
            // at() may turn this column's raw KEEP into the shell beside an immediate raw WATER source. The source
            // surface of one course changes by at most one block across a horizontal block except at a fall (whose
            // lower section's vault/top already reaches the upper pool); sump dive has the same one-block bound, and
            // confluences are flat. Include that one-block vertical envelope so the generator visits and emits every
            // shell code at() can derive instead of observing a SEAL outside its [minY,maxY] loop.
            minY=lowest-1;maxY=highest+1;
        }
        /** Union of all arms reaching one column. Public scalar fields describe the wet arm nearest the column (or the
         *  nearest arm); block, biome and habitat queries below inspect every arm. */
        private Column(Column[] parts) {
            this.parts=parts;Column p=parts[0];for(var q:parts) if(q.wet&&!p.wet||(q.wet==p.wet&&Math.abs(q.d)<Math.abs(p.d))) p=q;
            owner=p.owner;course=p.course;river=p.river;courseId=p.courseId;s=p.s;d=p.d;lx=p.lx;lz=p.lz;taper=p.taper;level=p.level;upper=p.upper;vault=p.vault;lip=p.lip;
            dive=p.dive;tube=p.tube;hood=p.hood;half=p.half;side=p.side;room=p.room;depth=p.depth;style=p.style;surface=p.surface;
            bed=p.bed;floor=p.floor;bottom=Arrays.stream(parts).mapToInt(q->q.bottom).min().orElse(p.bottom);
            top=Arrays.stream(parts).mapToInt(q->q.top).max().orElse(p.top);bedBlock=p.bedBlock;noise=p.noise;opening=p.opening;rho=p.rho;pool=p.pool;poolBed=p.poolBed;
            minY=Arrays.stream(parts).mapToInt(q->q.minY).min().orElse(p.minY);maxY=Arrays.stream(parts).mapToInt(q->q.maxY).max().orElse(p.maxY);
            blockX=p.blockX;blockZ=p.blockZ;
            ledgeHost=false;
            boolean anyRim=false,anyNotch=false,allSkip=true,anyOpen=false,anyWet=false,anyFlooded=false;double light=Double.POSITIVE_INFINITY;
            for(var q:parts) {
                anyRim|=q.rim;anyNotch|=q.notch;allSkip&=q.skip;anyOpen|=q.open;anyFlooded|=q.flooded;light=Math.min(light,q.entrance);
                if(q.wet&&water(merged(parts,q.level))) anyWet=true;
            }
            rim=anyRim;notch=anyNotch;skip=allSkip;open=anyOpen;wet=anyWet;flooded=anyFlooded;entrance=light;
        }
        /** More than one real course reaches this column. Decoration must leave the shared hydraulic junction alone. */
        public boolean confluence() {return parts!=null&&parts.length>1;}
        /**
         * Whether this final water voxel contains raw water authored by the named trunk or tributary course.
         *
         * <p>The scalar geometry fields select one representative arm of a union column and cannot establish
         * hydraulic lineage at a confluence.  This query inspects each immutable arm, but still requires the merged
         * final code to be WATER/FALLING so a mismatched head that the union seals is never reported as connected.</p>
         */
        public boolean wetCourse(long namedCourseId,int y) {
            if(!water(at(y))) return false;
            return componentWetCourse(namedCourseId,y);
        }
        private boolean componentWetCourse(long namedCourseId,int y) {
            if(parts==null)return courseId==namedCourseId&&water(raw(y,false));
            for(var part:parts)if(part.componentWetCourse(namedCourseId,y))return true;
            return false;
        }
        /** Modeled floor of an authored walking ledge, or {@link Integer#MIN_VALUE} outside it. The selected bank is
         *  stable for a whole course. Its section is widened before columns are sampled, and every returned column has
         *  sealed support under two final AIR blocks. Hydraulic transitions and daylight footprints are excluded. */
        public int ledgeFloor() {
            if(confluence()||!ledgeBand()||at(level)!=Block.SEAL||at(level+1)!=Block.AIR||at(level+2)!=Block.AIR) return Integer.MIN_VALUE;
            return level;
        }
        /** True where this column is still inside the river's water or its immediate banks: R201's biome. */
        public boolean river(int y0,int y1) {
            if(parts!=null) {
                boolean geometry=false;for(var part:parts) if(part.river(y0,y1)) {geometry=true;break;}
                return geometry&&finalWaterNear(y0,y1);
            }
            if(skip||open) return false;
            if(flooded) return Math.abs(d)<tube+1.5&&y1>=bed-1&&y0<=level-dive+2;
            boolean near=Math.abs(d)<half+1.5||opening!=null&&rho<pool+1.5;
            return near&&y1>=Math.min(bed,poolBed)-1&&y0<=level+2;
        }
        /** True where this column is inside the passage above the water, under its roof: passage air at the height or
         *  a block either side of it. Read off the outline itself rather than its bounding box, because a canyon's
         *  superellipse fills a third of the box it sits in and the box painted 31% of these quarts over dry rock. */
        public boolean passage(int y0,int y1) {
            if(parts!=null) {
                boolean geometry=false;
                for(var part:parts) if(!part.skip&&!part.open&&!part.flooded&&y1>=part.level+3&&Math.abs(part.d)<part.side+.5) {geometry=true;break;}
                if(!geometry) return false;for(int y=y0-1;y<=y1+1;y++) if(at(y)==Block.AIR) return true;return false;
            }
            if(skip||open||flooded||y1<level+3||Math.abs(d)>=side+.5) return false;
            for(int y=y0-1;y<=y1+1;y++) if(at(y)==Block.AIR) return true;
            return false;
        }
        /** How close to the water a ceiling over this column is: one over the water, falling off across the bank. */
        public double overWater() {
            if(parts!=null) {double best=0;for(var part:parts) best=Math.max(best,part.overWater());return best;}
            double dd=Math.abs(d);
            if(dd<half+.5||opening!=null&&rho<pool) return 1;
            return Math.exp(-(dd-half-.5)/2.2);
        }
        /** The block the carve wants at a height. */
        public Block at(int y) {
            Block block=raw(y);
            // Repair the shared shell from position-pure neighbouring raw intents. An air, old-fluid or noise-cave block
            // beside a source becomes rock, independent of which chunk asks first. FALLING is not a source and keeps its
            // plunge chamber. This is evaluated after every arm's hollow has been merged.
            if(block==Block.AIR||block==Block.KEEP||block==Block.WALL) {
                for(int[] d:NEIGHBOURS) if(owner.rawBlock(blockX+d[0],blockZ+d[1],y)==Block.WATER) return Block.SEAL;
                if(owner.rawBlock(blockX,blockZ,y+1)==Block.WATER) return Block.SEAL;
            }
            return block;
        }
        private static final int[][] NEIGHBOURS={{1,0},{-1,0},{0,1},{0,-1}};
        private Block raw(int y) {return raw(y,true);}
        private Block raw(int y,boolean allowLedge) {
            if(parts!=null) return merged(parts,y);
            if(skip||y<minY||y>maxY) return Block.KEEP;
            if(flooded) return flood(y);
            Block passage=passage(y,allowLedge),shaft=opening==null?Block.KEEP:shaft(y);
            return passage.ordinal()>=shaft.ordinal()?passage:shaft;
        }
        private static Block merged(Column[] parts,int y) {
            Block solid=Block.KEEP;boolean air=false,water=false,falling=false;
            for(var part:parts) {
                // The common junction owns its full cross-section. Suppress per-arm walking strips here so a ledge
                // cannot divide or roof the hydraulic union.
                Block block=part.raw(y,false);
                if(block==Block.AIR) air=true;else if(block==Block.WATER) water=true;else if(block==Block.FALLING) falling=true;
                else if(block.ordinal()>solid.ordinal()) solid=block;
            }
            // Two hydraulically joined arms may share air or share water. A mismatched water surface is a bank/rim,
            // never permission for the higher source to flood the lower arm's air.
            if(air&&(water||falling)) return Block.SEAL;
            if(falling) return Block.FALLING;if(water) return Block.WATER;if(air) return Block.AIR;return solid;
        }
        private boolean finalWaterNear(int y0,int y1) {
            for(int y=y0-2;y<=y1+2;y++) if(water(at(y))) return true;
            for(int[] d:NEIGHBOURS) {
                Column near=owner.column(blockX+d[0],blockZ+d[1]);if(near==null) continue;
                for(int y=y0-2;y<=y1+2;y++) if(water(near.at(y))) return true;
            }
            return false;
        }
        private boolean ledgeBand() {
            if(!ledgeHost||skip||flooded||rim||notch||open||entrance<32||vault!=level) return false;
            if(Math.signum(d)!=course.ledgeSide) return false;
            double dd=Math.abs(d);return dd>=half+.35&&dd<=Math.min(side-.45,half+2.65);
        }
        private boolean backwaterSide(){return course.backwaterAt(s)&&!skip&&!flooded&&!rim&&!notch&&!open&&entrance>=32&&vault==level&&Math.signum(d)==course.ledgeSide;}
        /** One-block overflow throat at the downstream end of an authored backwater. Stage inventories stop here and
         * route export to the existing lower river instead of treating the passage beyond it as stored volume. */
        private boolean stageSpillColumn(){if(!backwaterSide())return false;double dd=Math.abs(d),inner=half+.45,outer=Math.min(side-.25,half+4.8);return s-course.backwaterFrom<2.5&&dd>=inner+1.8&&dd<=outer-.85;}
        public boolean stageOutlet(int y){return y==level+1&&stageSpillColumn();}
        /** Air volume deliberately bounded by the backwater's banks, roof and spill throat. */
        public boolean stageStorage(int y){return backwaterSide()&&backwater(y)==Block.AIR&&!stageOutlet(y);}
        private Block backwater(int y) {
            double dd=Math.abs(d),along=Math.min(s-course.backwaterFrom,course.backwaterTo-s);
            double inner=half+.45,outer=Math.min(side-.25,half+4.8);
            if(dd<inner||dd>outer||along<0)return null;
            boolean bank=along<2.5||dd>outer-.85,sill=dd<inner+1.35;
            if(y<level-1)return Block.KEEP;
            if(y==level-1)return Block.SEAL;
            if(y==level)return bank&&!stageSpillColumn()?Block.SEAL:Block.WATER;
            if(y==level+1)return stageOutlet(y)?Block.AIR:bank||sill?Block.SEAL:Block.AIR;
            if(y==level+2)return Block.WALL;
            return null;
        }
        private Block passage(int y,boolean allowLedge) {
            if(backwaterSide()) {Block backwater=backwater(y);if(backwater!=null)return backwater;}
            if(allowLedge&&ledgeBand()) {
                if(y==level) return Block.SEAL;
                if(y==level+1||y==level+2) return Block.AIR;
            }
            double dd=Math.abs(d);
            // Beyond the ring only an open cut reaches, and a two-block shell outside its leaning walls is dried like the
            // passage wall is, or an aquifer pocket in the hillside beside the cut pours across the mouth.
            if(dd>=side+RING) return !open||y<=level+room?Block.KEEP:vee(y,dd)?Block.AIR:vee(y,dd-2)?Block.WALL:Block.KEEP;
            int seal=Math.max(Math.max(level,upper),lip);
            if(dd>=side) {
                if(y>=bottom&&y<=seal) return Block.SEAL;
                if(y>seal&&(outline(y,dd)||open&&vee(y,dd))) return Block.AIR;
                return y>seal&&y<=top?Block.WALL:Block.KEEP;
            }
            if(wet) {
                if(y<bed-2) return y>=bottom?Block.SEAL:Block.KEEP;
                if(y<bed) return Block.SEAL;
                if(y==bed) return bedBlock==Block.RIM?Block.SEAL:bedBlock;
                if(notch&&y>level&&y<=upper) return Block.FALLING;
                if(y<=floor) return y==floor&&rim?Block.RIM:Block.SEAL;
                if(y<=level) return Block.WATER;
            } else if(y<=floor) return y>=bottom?(y==floor&&rim?Block.RIM:Block.SEAL):Block.KEEP;
            if(y>level&&(outline(y,dd)||open&&vee(y,dd))) return Block.AIR;
            return y<=top?Block.WALL:Block.KEEP;
        }
        /** The passage outline above the water: a superellipse between a round tube and a tall canyon, its walls
         *  and roof frayed by block-scale noise so neither reads as a surface of revolution. */
        private boolean outline(int y,double dd) {
            double z=y-level;if(z<=0) return false;
            double canyon=Noise.smooth(Noise.clamp((style+.35)/.7,0,1));
            double p=2+4*canyon,q=2-.6*canyon;
            double fray=.16*Noise.value(noise^0x21L,lx/4.7,y/3.9,lz/4.7)+.07*Noise.value(noise^0x22L,lx/1.9,y/1.7,lz/1.9);
            double height=vault-level+room*(1+.14*Noise.value(noise^0x23L,lx/11.,.5,lz/11.))+1.3*Noise.value(noise^0x24L,lx/3.1,y/2.3,lz/3.1);
            double x=Math.max(0,dd/side+fray);
            height*=hood;
            if(height<=1) return false;
            return Math.pow(x,p)+Math.pow(z/height,q)<=1;
        }
        /** Above an open cut the walls lean back steeply, about sixty degrees from the horizontal. */
        private boolean vee(int y,double dd) {
            return y<=surface+3&&dd<=side+LEAN*(y-(level+room*.7))+1.2*Noise.value(noise^0x25L,lx/3.7,y/3.3,lz/3.7);
        }
        /** Below the sump: a flooded tube sealed on every side, and a band of sealed rock over it to three blocks above the
         *  pool, so no void over the flood can take its water. Neighbouring columns dive at most a block apart, and the
         *  ring is sealed five blocks under this column's own bed to cover the deeper of them. */
        private Block flood(int y) {
            double dd=Math.abs(d);
            if(dd<tube) {
                if(y>level-dive) return y<=level+3?Block.SEAL:Block.KEEP;
                if(y>bed) return Block.WATER;
                // Down to the tube's deepest floor, not just this column's: a shallow edge column beside the deepest water sealed
                // only two blocks under its own bed left that water against a void at the tip of one flood in 657.
                return y>=level-dive-(int)Math.ceil(depth)-5?Block.SEAL:Block.KEEP;
            }
            if(dd<tube+RING+1) return y>=level-dive-(int)Math.ceil(depth)-5&&y<=level+3?Block.SEAL:Block.KEEP;
            return Block.KEEP;
        }
        private Block shaft(int y) {
            var o=opening;
            if(rho>=pool+RING+o.radius()*1.3+6) return Block.KEEP;
            if(rho<pool) {
                if(y<poolBed-2) return Block.KEEP;
                if(y<=poolBed) return Block.SEAL;
                if(y<=o.level()) return Block.WATER;
            } else if(rho<pool+RING&&y<=o.level()&&y>=o.level()-6) return Block.SEAL;
            if(y>o.level()) {
                // R243, reported from play: "their holes should be somewhat smaller". The throat is rock and narrow, and it flares
                // only through the soil at the top of each column's own ground, so the lip is a slumped soil rim rather than a
                // stepped rock funnel. The funnel used to open from five blocks under the centre's ground at nearly a block per
                // block, a throat thirteen blocks across round a shaft five across, terraced in bare rock.
                double funnel=Math.max(0,y-(surface-SOIL))*FLARE;
                double radius=o.radius()*(1+.25*Noise.value(noise^0x31L,lx/5.1,y/4.3,lz/5.1))+funnel;
                if(rho<radius&&y<=surface+1) return Block.AIR;
                // Dried as high as the shaft is cut, four blocks over the higher of this column's ground and the centre's: on a slope
                // the ground beside the shaft stands higher than the centre's, and a ring stopping there left an aquifer pocket in
                // the hillside against the shaft's air.
                if(rho<radius+RING&&y<=Math.max(surface,o.surface())+4) return Block.WALL;
            }
            return Block.KEEP;
        }
        /** Whether the carve touches this column at all: a column that returns null never gets here. */
        public boolean carves() {
            if(parts!=null) {for(var part:parts) if(part.carves()) return true;return false;}
            return !skip;
        }
    }
}
