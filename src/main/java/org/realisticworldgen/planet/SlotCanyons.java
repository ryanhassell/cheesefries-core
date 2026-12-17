package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** R383. Slot canyons: Antelope Canyon, Buckskin Gulch, the Zebra and Spooky slots of the Escalante. A corridor cut into
 *  sandstone a block or two wide and twenty or more deep, curved the whole way, polished smooth by the floods that cut
 *  it, with fluted walls, chockstones wedged overhead and chambers here and there where the light comes down.
 *
 *  THE CAUSE, one clause each from fields the model already holds, and no clause able to carry it alone:
 *  <ul>
 *  <li>A FLASH FLOOD DRAINAGE LINE. {@link Drainage#accumulation} in a band: enough catchment above the head that a
 *      storm on it arrives as a wall of water, and not so much that the channel carries water all year -- a perennial
 *      river cuts a valley with a floodplain, which is R241's business and not this one. A slot is cut by a wash that
 *      is dry three hundred days a year.</li>
 *  <li>JOINTED, WELL-CEMENTED SANDSTONE. The cell's stratigraphic column ({@link Lithology#sequence}) is mostly
 *      sandstone or red sandstone and holds almost no mudstone. Both halves matter and they are different clauses:
 *      sandstone is what takes and keeps a vertical wall, and mudstone is what does NOT -- a mudstone bench slumps its
 *      walls back into a gully instead of standing them up, and a column that is mostly mudstone is {@link Yardangs}'s
 *      ground, not this one. The two rules are disjoint on that clause by construction.</li>
 *  <li>DRY COUNTRY. {@link Yardangs#dryWarm}, the dune seas' own dryness with a frost guard on it and without the grade
 *      term that does not mean the same thing on two presets. Slot canyons are a desert landform because the wall only
 *      survives where nothing grows on it and nothing freezes in its joints.</li>
 *  <li>A BENCH TO CUT INTO. Local relief low against the planet's own ({@link PlanetModel#typicalRelief}) and uplift
 *      under {@link RainbowMountains#UPLIFT_LOW}, so the beds are flat-lying and the ground the slot is cut into is a
 *      level sandstone bench. A slot in a hillside is a gully; what makes it a slot is that the ground either side of
 *      it is flat and the crack in it is invisible until a player is on top of it.</li>
 *  </ul>
 *  Never on evaporite, never in a lake or a wetland, never beside a landmark, and never where the sea is close enough
 *  to drown the floor.
 *
 *  THE FORM. A head cell is a cell that clears the bar and is the strongest within {@link #SEPARATION} metres of
 *  itself, so canyons are spaced by a physical distance rather than by a count of cells. From the head the centreline
 *  is walked DOWNHILL IN BLOCK SPACE -- seven blocks a step, choosing the lowest of three probes ahead, with inertia --
 *  which is the drainage line itself and is why the canyon runs downhill the whole way and ends where it meets a
 *  channel that can take its water. Onto that walk is added the sinuosity an entrenched meander has and a hillside
 *  gradient does not: a long swing and a tight wiggle, both perpendicular to the path.
 *
 *  Inside, three things make it a slot rather than a trench, and all three are smooth functions of position along the
 *  canyon and of HEIGHT, so what the voxels leave is a curved polished surface and never a noisy one:
 *  <ul>
 *  <li>THE CORRIDOR'S AXIS WANDERS WITH DEPTH. The centre of the cut at height y is offset sideways by two octaves
 *      whose wavelengths are vertical as well as along-canyon. That is what a flood does -- it cuts on the outside of
 *      every bend and it cuts a different bend at every stage -- and it is what puts rock over a player's head: where
 *      the axis has moved further sideways than the corridor is wide, the rock above the floor is unbroken and the sky
 *      is gone.</li>
 *  <li>THE WALLS FLUTE. The half width is modulated by the same kind of field, so the wall bulges and draws in as it
 *      goes down, which is the fluting of a scoured wall.</li>
 *  <li>CHAMBERS. A few places along the run open out to {@link #CHAMBER_WIDE} blocks over a span of twenty or thirty,
 *      and there the cut reaches the rim wide open -- so the shafts of R368 have a hole to stand in, and the light
 *      comes down there and nowhere else.</li>
 *  </ul>
 *  CHOCKSTONES are the one thing the carve puts back: a boulder washed in from above and jammed between the walls, as
 *  wide as the corridor plus the bite it takes into the rock either side, so it is wedged and not floating. They only
 *  fall where the corridor is narrow enough to hold one.
 *
 *  THE FLOOD is {@link Flood}, and it is the reason the place is dangerous: rain on the catchment above the head,
 *  which a player can see from the rim and not from the floor, arrives down the canyon as a surge. Everything about
 *  the timing is here, as a pure function of how long it has been raining and how far down the canyon a column is, so
 *  it can be measured; the water blocks are laid by the server hook that reads it.
 *
 *  Not terrain in the sampler's sense: nothing here moves a column the sampler returns, exactly as {@link Tiankengs}
 *  moves none. The generator cuts the canyon into the chunk after the cave rivers and dresses it after the surface
 *  pass, and the census and the renders read the same two answers. Canyons are built per tile on demand, so a chunk on
 *  the other side of the planet costs one array lookup. */
public final class SlotCanyons {
    private static final long SALT=0x5107_CA97L;

    // ---------------------------------------------------------------- the cause
    /** Least share of the cell's stratigraphic column that is sandstone or red sandstone. */
    public static final double SANDSTONE=.55;
    /** Most mudstone the column may hold. Above this the beds are soft and the walls slump back into a gully instead
     *  of standing up: the model's two sandstone-basin columns carry exactly one mudstone bed in five and the
     *  mudstone-led sequences carry two or three, so this line is the line between them and is set where it is for
     *  that reason rather than as a round number. */
    public static final double MUDSTONE_MOST=.25;
    /** Dryness at which a slot starts and is fully developed ({@link Yardangs#dryWarm}). */
    public static final double ARID_LOW=.20,ARID_FULL=.58;
    /** The drainage band, as SHARES OF THE MODEL'S OWN CHANNEL BAR ({@link RiverNetwork#channels} carries a traced
     *  channel where the accumulation reaches five units at the configured density).
     *
     *  Written against that bar rather than in absolute units, because the whole clause is one sentence about it: a
     *  slot canyon is cut by a wash that has a catchment but NO perennial channel, and the model has already decided
     *  where a perennial channel is. Absolute numbers were tried first and admitted heads carrying thirty times the
     *  channel bar, which are rivers; every walk from them met standing water within fifty blocks and no canyon was
     *  ever built. Over {@link #FLOW_MIN} of the bar there is enough catchment for a storm on it to arrive as a flood;
     *  at the bar itself the drainage is a river and cuts a valley instead. Both ends fade. */
    public static final double FLOW_MIN=.05,FLOW_FULL=.22,FLOW_FULL_HIGH=.88,FLOW_MAX=1.0;
    /** Local relief, as a multiple of the planet's mean relief over land, at which the bench stops being a bench. */
    public static final double FLAT_FROM=.50,FLAT_GONE=1.20;
    /** Uplift under which the beds are flat-lying beyond argument; the clause is gone at
     *  {@link RainbowMountains#UPLIFT_LOW}, where R218's folded red beds begin. */
    static final double UNFOLDED_FULL=3.0;
    /** Potential a cell needs before it can be the head of a canyon. Read on the geometric mean of the clauses, for
     *  the reason {@link Yardangs#potential} sets out: the product of five clauses is a reading of how many clauses
     *  there are and not of how good the ground is. */
    public static final double HEAD_BAR=.18;
    /** How far apart two heads must be, in metres: a physical spacing, so the same rule means the same thing on a
     *  64 m grid and on a kilometre one. */
    public static final double SEPARATION=850;

    // ---------------------------------------------------------------- the run
    /** The tile the heads are binned in, in blocks. A canyon never runs further than a tile from its head, so a chunk
     *  needs the nine tiles round it and no more. */
    public static final int TILE=640;
    /** How long a canyon runs, in blocks, and how far it steps between recorded points. A walk that meets water or
     *  runs off its bench earlier keeps what it has, down to {@link #LENGTH_KEEP}. */
    public static final double LENGTH_MIN=190,LENGTH_MAX=600,LENGTH_KEEP=120,STEP=7;
    /** The entrenched meander: how far the centreline swings either side of the fall line and over what length, and
     *  the tighter second wiggle on top of it. A slot's plan is not the plan of the hillside it is cut into -- the
     *  meander was inherited from a sheet with no gradient at all and then cut down vertically, which is why the bends
     *  are far tighter than the slope that drives the water through them. */
    static final double SWING=31,SWING_LENGTH=70,WIGGLE=6.5,WIGGLE_LENGTH=19;
    /** How deep the canyon cuts below the bench, in blocks: the draw per canyon, and the profile along the run -- a
     *  slot starts as a crack at the head, is deepest through the middle and opens out again at the mouth. */
    public static final double DEPTH_MIN=21,DEPTH_MAX=46;
    /** Least median depth a walk must reach along its own run before it is kept as a canyon, and the least share of its
     *  length that its head-to-mouth straight line must be, so a walk that doubled back is thrown away. */
    public static final double DEPTH_KEEP=16,STRAIGHT_LEAST=.40;
    static final double HEAD_SHARE=.16,MOUTH_SHARE=.16;
    /** Half width of the corridor, in blocks, before the belly, the lip and the fluting multiply it: a slot is one or
     *  two blocks wide, so the half width a reach starts from is under one. At .62 to 1.35 the measured corridor came
     *  out 4.6 blocks across at the floor, which is a gorge. */
    static final double HALF_MIN=.38,HALF_MAX=.82;
    /** The corridor's axis as it goes down: how far it wanders sideways and over what wavelengths, along the canyon
     *  and vertically. The VERTICAL wavelength is the whole point -- an axis that wandered only along the canyon would
     *  give a curved trench with vertical walls, which is a trench. */
    static final double WANDER=1.9,WANDER_ALONG=44,WANDER_UP=11,WANDER_FINE=.75,FINE_ALONG=15,FINE_UP=4.2;
    /** The fluting: how many BLOCKS of half width a wall gains or loses, and the wavelengths it does it over.
     *
     *  In blocks and not as a share of the width, which is what it was at first. A slot's half width is well under one
     *  block, so a thirty-percent flute is two tenths of a block: it does not survive the rounding to whole blocks at
     *  all, and the first eye view showed two walls as flat as sawn boards. A flute has to be about a block deep to be
     *  a flute in a world made of blocks. */
    static final double FLUTE=.75,FLUTE_ALONG=19,FLUTE_UP=6.5;
    /** The lip: how much wider the cut is in its top blocks, where the bench weathers back into the crack, and over
     *  how many blocks that flare dies away. */
    static final double LIP=1.5,LIP_DEPTH=3.5;
    /** The belly: how much wider the corridor is at flood height than at the rim. A flood runs along the floor and
     *  scours what it can reach, so the cut is widest a few blocks up from the bed. */
    static final double BELLY=.38,BELLY_HEIGHT=.30;
    /** The chambers: how many blocks of run there are per chamber, how wide the widest gets, and how long one is. */
    public static final double CHAMBER_EVERY=150,CHAMBER_WIDE=6,CHAMBER_LENGTH=26;
    /** The chockstones: how many blocks of run there are per stone, how thick one is, and the widest corridor one can
     *  wedge in. Wider than that and the boulder would have gone to the bottom. */
    public static final double CHOCK_EVERY=52,CHOCK_WEDGE=2.4;
    /** How far a chockstone bites into the rock either side of the corridor, in blocks: it is jammed, not balanced. */
    static final double CHOCK_BITE=.9;
    /** Blocks of rock the carve keeps round the corridor, so no aquifer pocket opens out of a wall. */
    static final int SEAL=2;
    /** How far up the wall the floods reach and polish it, as a share of the depth. */
    public static final double POLISH=.42;
    /** Blocks of washed sand and gravel on the floor. */
    static final int BED=2;
    /** The outermost a column can lie from the centreline and still be the canyon's business. */
    static final double OUTER=CHAMBER_WIDE+LIP+SEAL+2;

    // ---------------------------------------------------------------- the flood
    /** R383's hazard. Rain on the catchment, and the canyon fills.
     *
     *  Every number here is a time in ticks or a depth in blocks, and every one of them is a pure function of how long
     *  it has been raining over the catchment and how far down the canyon a column stands, so the rule can be measured
     *  without a running game and the server hook that lays the water has no judgement of its own to make.
     *
     *  THE WARNING is the shape of the curve and not a message: for {@link #LAG} ticks after the rain starts nothing
     *  happens on the floor at all, which is the time it takes the storm's water to reach the channel; then the surge
     *  travels down the canyon at {@link #SPEED} blocks a tick, so it arrives at the head long before the mouth and a
     *  player anywhere below the head hears it coming down the walls before it reaches them. The rain itself is the
     *  warning a player can SEE, and only from the rim: standing on the bench the storm is on the skyline, and
     *  standing on the floor there are twenty blocks of sandstone between them and the sky.
     *
     *  THE DEPTH is the catchment's own: the discharge at the head divided by the width the canyon gives it. A slot a
     *  block and a half wide takes the same storm as a chamber eight blocks wide and stands it four times as deep,
     *  which is exactly why these canyons kill people. Capped at {@link #DEPTH_CAP} so a player who is up a wall is
     *  above it. */
    public record Flood(double level,double front,double peak) {
        /** Whether a column at this height is under water. */
        public boolean floods(double floorY,double y) {return y<floorY+level;}
    }
    /** Ticks between the rain starting and the first water reaching the head of the canyon. */
    public static final int LAG=420;
    /** How fast the surge runs down the canyon, in blocks a tick, and over how many ticks it rises to its peak once
     *  the front has passed. */
    public static final double SPEED=.55;
    public static final int RISE=140;
    /** How long the flood holds its peak once the rain has stopped, and the ticks it takes to fall away after that. */
    public static final int HOLD=260,FALL=1600;
    /** The deepest a flood gets, in blocks, and the depth one block of corridor width is worth per unit of discharge. */
    public static final double DEPTH_CAP=11,DEPTH_PER_FLOW=1.35;

    // ---------------------------------------------------------------- the block codes
    public enum Block {KEEP,AIR,FLOOR,SEAL,CHOCK,SAND,GRAVEL,POLISHED,POOL}

    /** One canyon: where it starts, the polyline it runs along, and the floor it grades down. Face-local blocks. */
    public static final class Canyon {
        public final int id,face;
        /** Recorded centreline points, {@link #STEP} blocks apart, in face-local blocks, and the along-canyon distance
         *  of each. */
        public final double[] px,pz,ps;
        /** The bench height over each point and the canyon floor under it. */
        public final double[] rim,floor;
        public final int points;
        /** The whole run's length in blocks, the discharge over the head, and the seed of everything drawn per canyon. */
        public final double length,discharge;
        public final long draw;
        /** World blocks of the head, for the locator and the reports. */
        public final double headX,headZ;
        /** Where the chambers are along the run, and where the chockstones are and how high above the floor. */
        final double[] chamberAt,chockAt,chockUp;
        /** Blocks the bounding box of the whole canyon covers, face-local. */
        final double minX,maxX,minZ,maxZ;
        /** Point indices reachable from each 16-block bin of the box. */
        private final Map<Long,int[]> bins;

        Canyon(int id,int face,double[] px,double[] pz,double[] ps,double[] rim,double[] floor,int points,
               double discharge,long draw,double headX,double headZ,double[] chamberAt,double[] chockAt,double[] chockUp) {
            this.id=id;this.face=face;this.px=px;this.pz=pz;this.ps=ps;this.rim=rim;this.floor=floor;this.points=points;
            this.discharge=discharge;this.draw=draw;this.headX=headX;this.headZ=headZ;
            this.chamberAt=chamberAt;this.chockAt=chockAt;this.chockUp=chockUp;
            length=ps[points-1];
            double x0=Double.MAX_VALUE,x1=-Double.MAX_VALUE,z0=Double.MAX_VALUE,z1=-Double.MAX_VALUE;
            for(int i=0;i<points;i++) {
                x0=Math.min(x0,px[i]);x1=Math.max(x1,px[i]);z0=Math.min(z0,pz[i]);z1=Math.max(z1,pz[i]);
            }
            minX=x0-OUTER;maxX=x1+OUTER;minZ=z0-OUTER;maxZ=z1+OUTER;
            var built=new HashMap<Long,List<Integer>>();
            for(int i=0;i<points;i++) {
                int b0x=(int)Math.floor((px[i]-OUTER)/16),b1x=(int)Math.floor((px[i]+OUTER)/16);
                int b0z=(int)Math.floor((pz[i]-OUTER)/16),b1z=(int)Math.floor((pz[i]+OUTER)/16);
                for(int bz=b0z;bz<=b1z;bz++) for(int bx=b0x;bx<=b1x;bx++)
                    built.computeIfAbsent((long)bx<<32^(bz&0xFFFFFFFFL),k->new ArrayList<>()).add(i);
            }
            bins=new HashMap<>(built.size()*2);
            for(var e:built.entrySet()) {
                int[] a=new int[e.getValue().size()];
                for(int k=0;k<a.length;k++) a[k]=e.getValue().get(k);
                bins.put(e.getKey(),a);
            }
        }
        /** How deep the canyon is at the point nearest its middle, for the census and the locator. */
        public double depth() {
            int mid=points/2;
            return rim[mid]-floor[mid];
        }
        /** Straight-line distance from head to mouth, for the sinuosity the census reports. */
        public double straight() {return Math.hypot(px[points-1]-px[0],pz[points-1]-pz[0]);}
        public double sinuosity() {return straight()<1?1:length/straight();}
        int[] near(double lx,double lz) {
            return bins.get((long)(int)Math.floor(lx/16)<<32^((int)Math.floor(lz/16)&0xFFFFFFFFL));
        }

        // ------------------------------------------------------------ the shape of the cut
        /** One of the per-point arrays read at an along-canyon distance, linearly between the two points either side.
         *  Linear and not nearest: a nearest read would step the floor by a whole block every seven, which is a flight
         *  of stairs down a canyon whose whole point is that the water runs. */
        public double at(double[] field,double s) {
            if(s<=0) return field[0];
            if(s>=ps[points-1]) return field[points-1];
            int lo=0,hi=points-1;
            while(hi-lo>1) {int mid=(lo+hi)>>>1;if(ps[mid]<=s) lo=mid;else hi=mid;}
            double span=ps[hi]-ps[lo];
            return span<1e-9?field[lo]:Noise.lerp(field[lo],field[hi],(s-ps[lo])/span);
        }
        /** How far a chamber opens the cut here, 0 where there is none and 1 at a chamber's middle. */
        public double chamber(double s) {
            double best=0;
            for(int i=0;i<chamberAt.length;i++) {
                double span=CHAMBER_LENGTH*(.65+.8*Noise.unit(draw^0x51L^(i*0x9E37L)));
                double t=Math.abs(s-chamberAt[i])/span;
                if(t>=1) continue;
                best=Math.max(best,Noise.smooth(1-t));
            }
            return best;
        }
        /** The corridor's axis at an along-canyon distance and a HEIGHT, in blocks either side of the centreline.
         *
         *  Two octaves, and both of them have a vertical wavelength as well as a wavelength along the run. That is the
         *  whole difference between a slot and a trench: a cut whose axis is the same at every height has two vertical
         *  planes for walls however much the plan curves, and a cut whose axis moves with height has rock over the
         *  floor wherever it has moved further than the corridor is wide. */
        public double axis(double s,double y) {
            // Straightened through a chamber, and that is what makes a chamber worth walking to. Everywhere else the
            // axis has moved further sideways between the floor and the rim than the corridor is wide, so the rock is
            // unbroken over a player's head and the slot is dark; in a chamber it has not, so the cut goes straight up
            // to the sky and R368's shafts have a hole to stand in. With the wander running through the chambers too,
            // the measured share of floor that can see the sky was nought.
            double open=1-chamber(s);
            return open*(WANDER*Noise.value(draw^0x61L,s/WANDER_ALONG,y/WANDER_UP,0)
                    +WANDER_FINE*Noise.value(draw^0x63L,s/FINE_ALONG,y/FINE_UP,0));
        }
        /** Half the corridor's width at an along-canyon distance and a height, {@code up} being the share of the way
         *  from the floor to the bench. The base width, the belly the flood scours a few blocks up, the flare where
         *  the bench weathers into the lip, the fluting, and the chambers. */
        public double half(double s,double up) {
            double base=HALF_MIN+(HALF_MAX-HALF_MIN)*(.5+.5*Noise.value(draw^0x67L,s/130.0,0,0));
            double belly=1+BELLY*Math.exp(-Math.pow((up-BELLY_HEIGHT)/.26,2));
            double lip=1+LIP*Noise.smooth(Noise.clamp((up-(1-LIP_DEPTH/26.0))/(LIP_DEPTH/26.0),0,1));
            double flute=FLUTE*Noise.value(draw^0x6BL,s/FLUTE_ALONG,up*26/FLUTE_UP,0);
            double room=1+(CHAMBER_WIDE/Math.max(.8,base)-1)*chamber(s);
            return Math.max(.45,base*belly*lip*room+flute);
        }
        /** Whether a chockstone is wedged here: a boulder washed in from the bench above and jammed between the walls
         *  a few blocks over the floor, only where the corridor is narrow enough to hold one. */
        public boolean chock(double s,double above,double depth,double half) {
            if(half>CHOCK_WEDGE) return false;
            for(int i=0;i<chockAt.length;i++) {
                double span=1.1+1.6*Noise.unit(draw^0x71L^(i*0x9E37L));
                if(Math.abs(s-chockAt[i])>span) continue;
                // The stone's thickness is in BLOCKS, one or two of them, and its height is where it stuck. Written as
                // a SHARE of the depth the first time, a thick stone came to nine tenths of a block and fell between
                // two integer heights: the measured count of chockstone blocks over four canyons was zero.
                double base=Math.floor(chockUp[i]*depth);
                double thick=1+Math.floor(1.7*Noise.unit(draw^0x73L^(i*0x9E37L)));
                if(above>=base&&above<base+thick) return true;
            }
            return false;
        }
        /** Whether a plunge pool stands on the floor here: the potholes a fall at the head of a chamber grinds out,
         *  and the only standing water a dry canyon has. */
        public boolean pool(double s,double offset,double half) {
            if(chamber(s)<.55) return false;
            return Math.abs(offset)<half*.55&&Noise.value(draw^0x79L,s/9.0,0,0)>.15;
        }
    }

    // ---------------------------------------------------------------- the planet
    private final PlanetModel model;
    private final PlanetGrid grid;
    private final PlanetConfig config;
    private final long seed;
    private final double side;
    /** Per cell, 0..1: how strongly the cell is slot country, zero where it is not. */
    private final float[] potential;
    /** Per cell: whether any head lies near enough that a chunk over this cell can be reached by a canyon. */
    private final boolean[] near;
    private final int[] stage=new int[7];
    private final int heads;
    private final String census;
    /** Canyons by tile, built on demand. */
    private final Map<Long,List<Canyon>> tiles=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger built=new java.util.concurrent.atomic.AtomicInteger();
    /** Why a head's walk gave up, for the report: no downstream cell, too short a run, or no depth left in it. */
    final java.util.concurrent.atomic.AtomicIntegerArray rejected=new java.util.concurrent.atomic.AtomicIntegerArray(8);
    /** The reasons in order, for a report line. */
    public String walkCensus() {
        return String.format(Locale.ROOT,"%d canyons walked; heads rejected: %d with nowhere downhill, %d whose run was "
                +"too short, %d with no depth in them; walks ended at: edge %d, sea %d, a channel %d, off the bench %d, "
                +"full length %d",built.get(),rejected.get(0),rejected.get(1),rejected.get(2),
                rejected.get(3),rejected.get(4),rejected.get(5),rejected.get(6),rejected.get(7));
    }

    public static SlotCanyons of(PlanetModel model) {return model.slotCanyons();}

    SlotCanyons(PlanetModel model) {
        this.model=model;grid=model.grid;config=model.config;seed=model.seed;side=config.side();
        potential=new float[grid.count];
        for(int i=0;i<grid.count;i++) potential[i]=(float)potential(model,i,stage);
        // A head is a cell over the bar that no cell within SEPARATION metres beats. Ties are broken by a hash of the
        // cell, never by its index: an index tiebreak picks the lowest-numbered cell of a plateau of equal potential,
        // which is its north-west corner, and a field of canyons all hung off the north-west corner of something is a
        // lattice a player can see.
        int rings=(int)Math.clamp(Math.round(SEPARATION/config.cellWidth()),1,12);
        boolean[] head=new boolean[grid.count];int found=0;
        for(int i=0;i<grid.count;i++) {
            if(potential[i]<HEAD_BAR) continue;
            if(!strongest(i,rings)) continue;
            head[i]=true;found++;
        }
        heads=found;
        near=new boolean[grid.count];
        int reach=(int)Math.clamp(Math.ceil(LENGTH_MAX/config.cellWidth())+1,1,24);
        for(int i=0;i<grid.count;i++) {
            if(!head[i]) continue;
            for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) near[grid.neighbor(i,dx,dz)]=true;
        }
        this.headCell=head;
        census=String.format(Locale.ROOT,"%d slot canyon heads from %d land cells, %d on sandstone with no mudstone, "
                        +"%d dry, %d on a flash-flood wash, %d on a flat bench, %d unfolded, %d over the bar",
                heads,stage[0],stage[1],stage[2],stage[3],stage[4],stage[5],stage[6]);
    }
    private final boolean[] headCell;

    /** Whether no cell within {@code rings} beats this one on (potential, hash). */
    private boolean strongest(int cell,int rings) {
        double p=potential[cell];long h=Noise.mix(seed^SALT^cell);
        for(int dz=-rings;dz<=rings;dz++) for(int dx=-rings;dx<=rings;dx++) {
            int to=grid.neighbor(cell,dx,dz);
            if(to==cell) continue;
            double q=potential[to];
            if(q>p||q==p&&Noise.mix(seed^SALT^to)>h) return false;
        }
        return true;
    }

    /** How strongly a coarse cell is slot canyon country, 0 to 1. {@code stages} counts the cells passing each clause. */
    static double potential(PlanetModel model,int cell,int[] stages) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+14) return 0;
        stages[0]++;
        var sequence=model.lithology.sequence(cell);
        double sand=Yardangs.share(sequence,Lithology.Unit.SANDSTONE)+Yardangs.share(sequence,Lithology.Unit.RED_SANDSTONE);
        if(sand<SANDSTONE||Yardangs.share(sequence,Lithology.Unit.MUDSTONE)>MUDSTONE_MOST) return 0;
        stages[1]++;
        if(model.sediment(cell)==Sediment.EVAPORITE.ordinal()) return 0;
        // R271's ridges take the ground first where the two could meet. Both rules like flat, dry, sandy country, and
        // the model's sandstone-basin columns pass the yardangs' soft-bed clause as well as this one; what separates
        // them physically is the LAKE BEDS. A yardang field stands in the unconsolidated silts round a dry pan
        // (Yardangs.panMargin), which no flood cuts a standing wall into, and a slot canyon needs the cemented bench
        // instead. So the ground a kept yardang field holds is not slot country, and a cell can never be both.
        if(Yardangs.of(model).cellPotential(cell)>0) return 0;
        double arid=Noise.smooth(Noise.clamp((Yardangs.dryWarm(model,cell)-ARID_LOW)/(ARID_FULL-ARID_LOW),0,1));
        if(arid<=0) return 0;
        stages[2]++;
        double wash=wash(model,cell);
        if(wash<=0) return 0;
        // And no traced channel at the head or beside it: a slot is cut by the wash, not on a river's bank.
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(model.rivers.contains(model.grid.neighbor(cell,dx,dz))) return 0;
        stages[3]++;
        double flat=1-Noise.smooth(Noise.clamp((Yardangs.smoothRelief(model,cell)/model.typicalRelief-FLAT_FROM)
                /(FLAT_GONE-FLAT_FROM),0,1));
        if(flat<=0) return 0;
        stages[4]++;
        double unfolded=1-Noise.smooth(Noise.clamp((model.uplift(cell)-UNFOLDED_FULL)
                /(RainbowMountains.UPLIFT_LOW-UNFOLDED_FULL),0,1));
        if(unfolded<=0) return 0;
        stages[5]++;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            if(model.landmarks.site(model.grid.neighbor(cell,dx,dz))!=null) return 0;
        // How well the sand clause is met carries as much weight as the rest: a bench that is nine tenths sandstone
        // stands better walls than one that is barely over the bar.
        double cemented=Noise.clamp((sand-SANDSTONE)/(1-SANDSTONE),0,1)*.5+.5;
        double p=Math.pow(arid*wash*flat*unfolded*cemented,1/5.0);
        if(p>=HEAD_BAR) stages[6]++;
        return p;
    }
    /** Whether a cell is ground a slot can still be cut through: the two clauses that are about the ROCK and the AIR
     *  rather than about a head. A canyon may run off the cell that started it -- it is hundreds of blocks long and a
     *  cell may be sixty-four -- but it may not run off its own bench into limestone, into a wet ecoregion or onto an
     *  evaporite floor, because a wall cut in those does not stand. */
    static boolean canCut(PlanetModel model,int cell) {
        if(model.sediment(cell)==Sediment.EVAPORITE.ordinal()) return false;
        // And never into a yardang field, wherever the walk has got to: the head refuses one already, but a canyon is
        // hundreds of blocks long and may reach one on its way down. Measured on CUBE, five columns were claimed by
        // both rules before the walk was stopped at the ridges as well as started away from them.
        if(Yardangs.of(model).cellPotential(cell)>0) return false;
        var sequence=model.lithology.sequence(cell);
        double sand=Yardangs.share(sequence,Lithology.Unit.SANDSTONE)+Yardangs.share(sequence,Lithology.Unit.RED_SANDSTONE);
        if(sand<SANDSTONE||Yardangs.share(sequence,Lithology.Unit.MUDSTONE)>MUDSTONE_MOST) return false;
        return Yardangs.dryWarm(model,cell)>ARID_LOW*.6;
    }
    /** How much of a flash-flood wash the cell's drainage is, 0 to 1: a trapezoid over the band, read as a share of
     *  the model's own channel bar. */
    static double wash(PlanetModel model,int cell) {
        double bar=5/model.config.riverDensity();
        double flow=model.drainage.accumulation(cell)/bar;
        if(flow<=FLOW_MIN||flow>=FLOW_MAX) return 0;
        if(flow<FLOW_FULL) return Noise.smooth((flow-FLOW_MIN)/(FLOW_FULL-FLOW_MIN));
        if(flow<=FLOW_FULL_HIGH) return 1;
        return 1-Noise.smooth((flow-FLOW_FULL_HIGH)/(FLOW_MAX-FLOW_FULL_HIGH));
    }

    public String census() {return census;}
    /** R385. How much of a sand sea's sand lies on this country, 0..1: none on the benches a slot canyon is cut in and
     *  whole off them. A bench a flash flood scours clean is bare cemented sandstone, which is why the canyon can be cut
     *  into it at all, and a canyon cut through a dune would have walls of loose sand. Read interpolated off the cells'
     *  own potential, so the sand thins out across the bench's edge instead of stopping at a cell wall. */
    public double sandSurviving(int face,double u,double v) {
        double p=grid.interpolate(potential,face,u,v);
        return 1-Noise.smooth(Noise.clamp((p-SAND_FROM)/(HEAD_BAR-SAND_FROM),0,1));
    }
    /** Potential under which a bench keeps the sand a sand sea lays on it. */
    static final double SAND_FROM=.05;
    public int headCount() {return heads;}
    public double cellPotential(int cell) {return potential[cell];}
    public boolean nearCell(int cell) {return near[cell];}
    /** How many canyons have actually been walked out so far, for a report's cost line. */
    public int builtCount() {return built.get();}

    // ---------------------------------------------------------------- face-local coordinates
    /** Face and face-local blocks of a world column, or null off the planet. */
    public double[] local(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        if(u<-1||u>=1||v<-1||v>=1) return null;
        return new double[]{p.face(),(u+1)*side*.5,(v+1)*side*.5};
    }
    /** World blocks of a face-local point. */
    public double[] world(int face,double lx,double lz) {
        if(config.topology()==PlanetConfig.Topology.CUBE) return CubeAtlas.world((int)side,face,lx*2/side-1,lz*2/side-1);
        return new double[]{lx-side*.5,lz-side*.5};
    }
    private PlanetModel.Sample sampleLocal(int face,double lx,double lz) {
        return model.sampleFace(face,lx*2/side-1,lz*2/side-1);
    }

    // ---------------------------------------------------------------- the canyons of a tile
    private static long tileKey(int face,int tx,int tz) {return ((long)face<<42)^((long)tx<<21)^(tz&0x1FFFFFL);}

    /** Every canyon whose head lies in one tile, built once and held. */
    public List<Canyon> tileCanyons(int face,int tx,int tz) {
        return tiles.computeIfAbsent(tileKey(face,tx,tz),k->buildTile(face,tx,tz));
    }
    private List<Canyon> buildTile(int face,int tx,int tz) {
        double lx0=tx*(double)TILE,lz0=tz*(double)TILE;
        if(lx0<0||lz0<0||lx0>=side||lz0>=side) return List.of();
        // The head cells of this tile: the cells whose own block centre falls inside it. Walked over the cell window
        // the tile covers, which is one cell on VERY_LARGE and a hundred on SMALL.
        int n=grid.n;
        int gx0=(int)Math.floor(lx0/side*n)-1,gx1=(int)Math.ceil((lx0+TILE)/side*n)+1;
        int gz0=(int)Math.floor(lz0/side*n)-1,gz1=(int)Math.ceil((lz0+TILE)/side*n)+1;
        List<Canyon> out=null;
        for(int gz=gz0;gz<=gz1;gz++) for(int gx=gx0;gx<=gx1;gx++) {
            if(gx<0||gz<0||gx>=n||gz>=n) continue;
            int cell=grid.index(face,gx,gz);
            if(!headCell[cell]) continue;
            double clx=(gx+.5)*side/n,clz=(gz+.5)*side/n;
            if(clx<lx0||clz<lz0||clx>=lx0+TILE||clz>=lz0+TILE) continue;
            var canyon=walk(face,cell,clx,clz);
            if(canyon==null) continue;
            if(out==null) out=new ArrayList<>(2);
            out.add(canyon);
        }
        return out==null?List.of():List.copyOf(out);
    }

    /** Walks one canyon downhill from its head cell, in block space. Returns null where the walk cannot make a canyon
     *  worth the name -- too short, drowned, or off its own ground within a few steps. */
    private Canyon walk(int face,int cell,double lx,double lz) {
        long draw=Noise.mix(seed^SALT^0x9A1L^cell);
        int sea=config.seaLevel();
        double target=LENGTH_MIN+(LENGTH_MAX-LENGTH_MIN)*Noise.unit(draw^0x11L);
        int cap=(int)Math.ceil(target/STEP)+2;
        double[] px=new double[cap],pz=new double[cap],ps=new double[cap],rim=new double[cap];
        // The first heading: towards the cell the drainage says this one runs into, which is the fall line the coarse
        // graph already solved. Off the graph (an outlet with nowhere to go) the walk has no canyon to make.
        int down=model.drainage.downstream(cell);
        if(down<0||grid.face(down)!=face) {rejected.incrementAndGet(0);return null;}
        double dirX=(grid.x(down)-grid.x(cell)),dirZ=(grid.z(down)-grid.z(cell));
        double dl=Math.hypot(dirX,dirZ);
        if(dl<1e-6) {rejected.incrementAndGet(0);return null;}
        dirX/=dl;dirZ/=dl;
        double x=lx,z=lz,s=0;int count=0,offBench=0;
        while(count<cap&&s<=target) {
            if(x<4||z<4||x>=side-4||z>=side-4) {rejected.incrementAndGet(3);break;}
            var here=sampleLocal(face,x,z);
            if(here.height()<=sea+8) {rejected.incrementAndGet(4);break;}
            double[] w0=world(face,x,z);double wx=w0[0],wz=w0[1];
            // The mouth: where the wash runs into WATER -- a river's own channel, a lake, the sea -- the slot ends and
            // gives its flood up. Stopping here is why no canyon ever cuts across a river.
            //
            // Water and not a channel, and the difference emptied the rule: a slot canyon IS an incised wash, so its
            // head stands on the drainage line by construction and every column of it is near a channel. Measured on
            // seed 847, a channelDistance gate stopped all three of SMALL's walks and all eight of MEDIUM's at the
            // seventh step, which is the first step the gate was allowed to fire on, and no canyon was ever built.
            if(count>6&&Double.isFinite(here.water())&&here.water()>here.height()) {rejected.incrementAndGet(5);break;}
            // The walk leaves its own ground: the bench has run out, and so has the canyon. Asked of the ROCK and the
            // air rather than of the head's own potential, because the potential is a reading of a head -- it carries
            // the drainage band and the strongest-of-its-neighbours draw -- and a canyon four hundred blocks long
            // crosses six cells on SMALL of which the head is one. Measured: with the potential as the test, every
            // head on SMALL and MEDIUM walked six steps and gave up, and no canyon was ever built.
            // Three steps of grace off the bench before the walk gives up: a coarse cell is a discrete answer to a
            // continuous question, the lithology boundary is warped at block scale anyway, and a canyon's last twenty
            // blocks opening out onto softer ground is what a mouth is. Stopping on the first failing cell threw away
            // four of MEDIUM's six walks before any of them reached its own minimum length.
            if(count>6&&!canCut(model,grid.cellAt(wx,wz))) {
                if(++offBench>3) {rejected.incrementAndGet(6);break;}
            } else offBench=0;
            px[count]=x;pz[count]=z;ps[count]=s;rim[count]=here.height();count++;
            // Three probes a step and a half ahead, at the heading and thirty-eight degrees either side; the lowest
            // wins, blended with the heading so the line keeps its momentum through a flat.
            double best=Double.MAX_VALUE,bx=dirX,bz=dirZ;
            for(int k=-1;k<=1;k++) {
                double a=Math.atan2(dirZ,dirX)+k*.66;
                double nx=Math.cos(a),nz=Math.sin(a);
                double probe=sampleLocal(face,x+nx*STEP*1.5,z+nz*STEP*1.5).height();
                if(probe<best) {best=probe;bx=nx;bz=nz;}
            }
            double mixX=dirX*.72+bx*.28,mixZ=dirZ*.72+bz*.28;
            double ml=Math.hypot(mixX,mixZ);
            if(ml<1e-6) break;
            dirX=mixX/ml;dirZ=mixZ/ml;
            x+=dirX*STEP;z+=dirZ*STEP;s+=STEP;
            if(s>target) rejected.incrementAndGet(7);
        }
        if(count<8||ps[count-1]<LENGTH_KEEP) {rejected.incrementAndGet(1);return null;}
        // The entrenched meander, laid on the fall line: a long swing and a tight wiggle, both across the path.
        double[] mx=new double[count],mz=new double[count];
        for(int i=0;i<count;i++) {
            int a=Math.max(0,i-1),b=Math.min(count-1,i+1);
            double tx=px[b]-px[a],tz=pz[b]-pz[a];
            double tl=Math.hypot(tx,tz);
            if(tl<1e-6) {tx=1;tz=0;tl=1;}
            tx/=tl;tz/=tl;
            double off=SWING*Noise.value(draw^0x21L,ps[i]/SWING_LENGTH,0,0)
                    +WIGGLE*Noise.value(draw^0x23L,ps[i]/WIGGLE_LENGTH,0,0);
            // The swing is taken to nothing at both ends, so the head starts on its own cell and the mouth still
            // meets the channel the walk stopped at.
            double taper=Noise.smooth(Noise.clamp(ps[i]/40,0,1))*Noise.smooth(Noise.clamp((ps[count-1]-ps[i])/40,0,1));
            mx[i]=px[i]-tz*off*taper;mz[i]=pz[i]+tx*off*taper;
        }
        System.arraycopy(mx,0,px,0,count);System.arraycopy(mz,0,pz,0,count);
        // The along-canyon distance and the bench height re-read on the meandered line, so both mean what they say.
        ps[0]=0;
        for(int i=1;i<count;i++) ps[i]=ps[i-1]+Math.hypot(px[i]-px[i-1],pz[i]-pz[i-1]);
        for(int i=0;i<count;i++) rim[i]=sampleLocal(face,px[i],pz[i]).height();
        // The bench the slot is cut into: the rim smoothed over five points, because a slot is a crack in a level
        // surface and the surface's own metre of roughness is not part of its depth.
        double[] bench=new double[count];
        for(int i=0;i<count;i++) {
            double sum=0;int n2=0;
            for(int k=-2;k<=2;k++) {int j=Math.clamp(i+k,0,count-1);sum+=rim[j];n2++;}
            bench[i]=sum/n2;
        }
        // The floor: the depth profile under the bench, then made monotone downhill, because water runs one way.
        double deep=DEPTH_MIN+(DEPTH_MAX-DEPTH_MIN)*Noise.unit(draw^0x31L);
        double run=ps[count-1];
        double[] floor=new double[count];
        for(int i=0;i<count;i++) {
            double t=ps[i]/Math.max(1,run);
            double open=Noise.smooth(Noise.clamp(t/HEAD_SHARE,0,1))
                    *Noise.smooth(Noise.clamp((1-t)/MOUTH_SHARE,0,1));
            // A slow swell along the run, so one reach is deeper than the next as the beds harden.
            double vary=.82+.30*(.5+.5*Noise.value(draw^0x37L,ps[i]/210.0,0,0));
            floor[i]=bench[i]-deep*open*vary;
        }
        for(int i=1;i<count;i++) floor[i]=Math.min(floor[i],floor[i-1]);
        for(int i=0;i<count;i++) floor[i]=Math.max(floor[i],sea+4);
        // Deep enough along its own length to BE a slot canyon: R383 asks for twenty or more, and a cut nine blocks
        // deep is a gully whatever else is true of it. The median of the run rather than its best station, so a
        // canyon does not qualify on one deep chamber; measured on WRAPPED and LARGE, walks that ran straight onto
        // lower ground were coming through at a median depth of nine and ten.
        double[] deeps=new double[count];
        for(int i=0;i<count;i++) deeps[i]=bench[i]-floor[i];
        Arrays.sort(deeps);
        if(deeps[count/2]<DEPTH_KEEP) {rejected.incrementAndGet(2);return null;}
        // And not doubled back on itself: a walk that oscillates between two probes comes out as a knot with an
        // enormous sinuosity and no run in it. Measured on LARGE, one canyon read 9.35.
        if(Math.hypot(px[count-1]-px[0],pz[count-1]-pz[0])<ps[count-1]*STRAIGHT_LEAST) {rejected.incrementAndGet(2);return null;}
        double[] chamberAt=draws(draw^0x41L,run,CHAMBER_EVERY,40);
        double[] chockAt=draws(draw^0x43L,run,CHOCK_EVERY,50);
        double[] chockUp=new double[chockAt.length];
        for(int i=0;i<chockUp.length;i++) chockUp[i]=.25+.55*Noise.unit(draw^0x47L^(i*0x9E37L));
        var w=world(face,px[0],pz[0]);
        var canyon=new Canyon(built.getAndIncrement(),face,px,pz,ps,bench,floor,count,
                model.drainage.accumulation(cell),draw,w[0],w[1],chamberAt,chockAt,chockUp);
        return canyon;
    }
    /** Positions along a run, one per {@code every} blocks on average, each jittered within its own interval so the
     *  spacing is never a pitch. */
    private static double[] draws(long draw,double run,double every,int cap) {
        int n=(int)Math.clamp(Math.round(run/every),1,cap);
        double[] out=new double[n];
        for(int i=0;i<n;i++) out[i]=run*(i+.18+.64*Noise.unit(draw^(i*0x9E3779B9L)))/n;
        return out;
    }

    // ---------------------------------------------------------------- one block column
    private record Held(long key,Column column) {}
    private final Held[] recent=new Held[16384];
    private static final Column NONE=new Column();

    /** The canyon at one world block column, or null where none reaches. Racy direct-mapped memo, as the tiankeng's
     *  is: the answer is a pure function of position. */
    public Column column(int blockX,int blockZ) {
        long k=(long)blockX<<32^(blockZ&0xFFFFFFFFL);
        int slot=(int)(Noise.mix(k^SALT)&(recent.length-1));
        Held held=recent[slot];
        if(held!=null&&held.key()==k) return held.column()==NONE?null:held.column();
        Column c=compute(blockX,blockZ);
        recent[slot]=new Held(k,c==null?NONE:c);
        return c;
    }
    private Column compute(int blockX,int blockZ) {
        if(!near[grid.cellAt(blockX+.5,blockZ+.5)]) return null;
        double[] p=local(blockX+.5,blockZ+.5);
        if(p==null) return null;
        int face=(int)p[0];double lx=p[1],lz=p[2];
        int tx=(int)Math.floor(lx/TILE),tz=(int)Math.floor(lz/TILE);
        Canyon best=null;double bestD=Double.MAX_VALUE,bestS=0,bestSide=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            for(var canyon:tileCanyons(face,tx+dx,tz+dz)) {
                if(lx<canyon.minX||lx>canyon.maxX||lz<canyon.minZ||lz>canyon.maxZ) continue;
                int[] idx=canyon.near(lx,lz);
                if(idx==null) continue;
                for(int i:idx) {
                    // The segment from i to i+1: the projection onto it, clamped, gives the along-canyon distance and
                    // the signed offset across. Measured on the SEGMENT rather than on the point, because a point
                    // every seven blocks would print the corridor as a string of discs.
                    int j=Math.min(canyon.points-1,i+1);
                    double ax=canyon.px[i],az=canyon.pz[i],bx=canyon.px[j],bz=canyon.pz[j];
                    double ex=bx-ax,ez=bz-az,el=Math.hypot(ex,ez);
                    if(el<1e-6) continue;
                    double t=Noise.clamp(((lx-ax)*ex+(lz-az)*ez)/(el*el),0,1);
                    double cx=ax+ex*t,cz=az+ez*t;
                    double d=Math.hypot(lx-cx,lz-cz);
                    if(d>=bestD) continue;
                    bestD=d;best=canyon;
                    bestS=canyon.ps[i]+(canyon.ps[j]-canyon.ps[i])*t;
                    // Which side of the line, so the corridor's axis can move sideways and mean something.
                    bestSide=Math.signum((lx-cx)*(-ez/el)+(lz-cz)*(ex/el));
                }
            }
        }
        if(best==null||bestD>OUTER) return null;
        return new Column(this,best,blockX,blockZ,bestS,bestSide>=0?bestD:-bestD);
    }

    /** Whether any canyon can reach a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate,
     *  one cell lookup per corner before anything is built. */
    public boolean touches(int minX,int minZ) {
        for(int z=0;z<=16;z+=16) for(int x=0;x<=16;x+=16)
            if(near[grid.cellAt(minX+x+.5,minZ+z+.5)]) return true;
        return false;
    }

    /** How a canyon treats one block column, resolved once for every height. */
    public static final class Column {
        public final Canyon canyon;
        public final int x,z,minY,maxY;
        /** Along-canyon distance of this column, and its signed offset across the centreline in blocks. */
        public final double along,offset;
        /** The bench over this column and the canyon floor under it, as whole blocks. */
        public final int rimY,floorY;
        /** Whether the column stands over the corridor at any height at all. */
        public final boolean inside;
        /** How wide the corridor is at the rim here, which is what decides whether this is a chamber. */
        public final double rimHalf;
        private final byte[] code;
        /** The canyons this column was resolved by, for the pool's neighbours; null for the empty column. */
        private final SlotCanyons owner;
        /** Whether this column's plunge pool holds, worked out on first asking: 0 not yet, 1 yes, -1 no. */
        private volatile byte holds;
        static final byte OUT=0,AIR=1,BED=2,RING=3,STONE=4,WALL=5;

        private Column() {canyon=null;x=z=minY=maxY=rimY=floorY=0;along=offset=rimHalf=0;inside=false;code=new byte[0];owner=null;}

        Column(SlotCanyons owner,Canyon canyon,int blockX,int blockZ,double along,double offset) {
            this.canyon=canyon;this.x=blockX;this.z=blockZ;this.along=along;this.offset=offset;this.owner=owner;
            double bench=canyon.at(canyon.rim,along),bed=canyon.at(canyon.floor,along);
            // The column's OWN ground, not the centreline's: the bench is level to a metre or two and the cut has to
            // reach the sky at the column that is actually there, or the slot would be roofed over wherever the bench
            // happens to stand a block higher than its own mean.
            int ground=(int)Math.floor(owner.model.column(blockX,blockZ).height());
            rimY=Math.max(ground,(int)Math.floor(bench));
            floorY=(int)Math.floor(bed);
            minY=floorY-BED-2;maxY=rimY+2;
            rimHalf=canyon.half(along,1);
            code=new byte[Math.max(1,maxY-minY+1)];
            boolean open=false;
            for(int y=Math.max(minY,floorY-BED-1);y<=maxY;y++) {
                if(y<=floorY) {
                    // Under the floor: the bed the flood laid, then rock the carve keeps solid.
                    code[y-minY]=y>floorY-BED?BED:OUT;
                    continue;
                }
                if(y>rimY) break;
                double up=Noise.clamp((y-floorY)/Math.max(4.0,rimY-floorY),0,1);
                double axis=canyon.axis(along,y);
                double half=canyon.half(along,up);
                double d=Math.abs(offset-axis);
                if(d<half) {code[y-minY]=AIR;open=true;}
                else if(d<half+SEAL) code[y-minY]=RING;
                if(code[y-minY]==AIR&&canyon.chock(along,y-floorY,Math.max(4,rimY-floorY),half)) code[y-minY]=STONE;
            }
            inside=open;
            // The wall face: a block of rock with the corridor's air beside it at the same height, which is what the
            // polish and the flutes are seen on. Worked out here rather than in the dressing so the report and the
            // game agree about which blocks are wall.
            for(int y=Math.max(minY,floorY+1);y<=Math.min(maxY,rimY);y++) {
                if(code[y-minY]!=RING) continue;
                double up=Noise.clamp((y-floorY)/Math.max(4.0,rimY-floorY),0,1);
                double axis=canyon.axis(along,y);
                double half=canyon.half(along,up);
                if(Math.abs(offset-axis)<half+1.45) code[y-minY]=WALL;
            }
        }
        public boolean air(int y) {return y>=minY&&y<=maxY&&code[y-minY]==AIR;}
        /** Whether this column would carry a plunge pool by the chamber's own rule, before the pool is asked to hold. */
        boolean pooled() {return inside&&air(floorY+1)&&canyon.pool(along,offset,rimHalf);}

        /** WHETHER THE POOL HOLDS: a plunge pool is water standing one block over the floor, and the floor is GRADED --
         *  it falls the length of the canyon -- so a pool the chamber's rule draws across a step in the floor stands a
         *  block higher on one side of the step than the other, and the game runs the upper half into the lower. The
         *  world smoke counted 48 such faces at MEDIUM's first canyon. So a pool is laid only where the whole of it, every
         *  column joined to this one at the same floor, has rock or pool on every side at the water's height: where any
         *  side of it is open corridor, none of it is laid. Worked out on the model's own codes, so every chunk it
         *  crosses answers the same, and nothing is read from the world. */
        boolean poolHolds() {
            byte known=holds;
            if(known!=0) return known>0;
            boolean ok=owner!=null&&regionHolds();
            holds=ok?(byte)1:(byte)-1;
            return ok;
        }
        private boolean regionHolds() {
            int level=floorY+1;
            var seen=new java.util.HashSet<Long>();var queue=new java.util.ArrayDeque<Column>();
            queue.add(this);seen.add((long)x<<32^(z&0xFFFFFFFFL));
            while(!queue.isEmpty()) {
                var at=queue.poll();
                if(seen.size()>512) return false;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                    int nx=at.x+d[0],nz=at.z+d[1];
                    long key=(long)nx<<32^(nz&0xFFFFFFFFL);
                    if(seen.contains(key)) continue;
                    var n=owner.column(nx,nz);
                    // Beyond every canyon: the bench's own rock this deep under it.
                    if(n==null) continue;
                    // The same pool, level with this one: part of the body, and its own sides are asked in turn.
                    if(n.canyon==canyon&&n.floorY==floorY&&n.pooled()) {seen.add(key);queue.add(n);continue;}
                    // Anything else must be rock at the water's height; open corridor there is where the pool would run.
                    if(n.air(level)) return false;
                }
            }
            return true;
        }
        public boolean wall(int y) {return y>=minY&&y<=maxY&&code[y-minY]==WALL;}
        public boolean chockstone(int y) {return y>=minY&&y<=maxY&&code[y-minY]==STONE;}
        /** How far up the corridor the floods reach here. */
        public double polishTop() {return floorY+POLISH*(rimY-floorY);}

        /** The carve, run after the cave rivers and before the heightmaps are primed. */
        public Block carve(int y) {
            if(y<minY||y>maxY) return Block.KEEP;
            return switch(code[y-minY]) {
                case AIR -> Block.AIR;
                case BED -> Block.FLOOR;
                case RING,WALL -> Block.SEAL;
                case STONE -> Block.CHOCK;
                default -> Block.KEEP;
            };
        }
        /** The dressing, run after the surface pass: the washed bed on the floor, the polish on the wall the floods
         *  reach, and the plunge pool at the foot of a chamber. */
        public Block dress(int y) {
            if(y<minY||y>maxY) return Block.KEEP;
            byte c=code[y-minY];
            if(c==BED) {
                // Sand over gravel: the flood drops its sand where it slows and leaves its cobbles under it.
                if(y==floorY) return Block.SAND;
                return Block.GRAVEL;
            }
            if(c==WALL&&y<=polishTop()) return Block.POLISHED;
            if(c==AIR&&y==floorY+1&&canyon.pool(along,offset,rimHalf)&&poolHolds()) return Block.POOL;
            return Block.KEEP;
        }
    }

    // ---------------------------------------------------------------- the flood
    /** The flood in a canyon, {@code rainTicks} after the rain started over its catchment ({@code raining} false once
     *  the storm has passed, with {@code sinceStopped} ticks since). The level is in blocks over the floor at the
     *  along-canyon distance {@code s}; the front is how far down the canyon the water has reached. */
    public static Flood flood(Canyon canyon,double s,int rainTicks,boolean raining,int sinceStopped) {
        double peak=Math.min(DEPTH_CAP,DEPTH_PER_FLOW*Math.sqrt(Math.max(.4,canyon.discharge))
                /Math.max(.7,canyon.half(s,.25)));
        if(rainTicks<=LAG) return new Flood(0,0,peak);
        double front=(rainTicks-LAG)*SPEED;
        if(front<=s) return new Flood(0,front,peak);
        // Behind the front the water rises over RISE ticks. Once the rain has stopped the flood holds for HOLD ticks
        // and then drains away over FALL: a slot empties slowly, because the only way out is the mouth.
        double since=(rainTicks-LAG)-s/SPEED;
        double rise=Noise.smooth(Noise.clamp(since/RISE,0,1));
        double drain=raining?1:1-Noise.smooth(Noise.clamp((sinceStopped-(double)HOLD)/FALL,0,1));
        return new Flood(peak*rise*drain,front,peak);
    }

    // ---------------------------------------------------------------- the biome
    /** R383's claim at a block: inside the canyon's own walls, from a little under the floor to a little over the
     *  bench, and a narrow strip of the bench either side so a player walking the rim knows what is under them. */
    public boolean claims(int blockX,int y,int blockZ) {
        var c=column(blockX,blockZ);
        if(c==null) return false;
        if(y<c.floorY-6||y>c.rimY+6) return false;
        if(!(c.inside||Math.abs(c.offset)<=c.rimHalf+RIM_STRIP)) return false;
        // R271 keeps its own ground even here: the walk is stopped at a yardang field's cells, but a field's mask is
        // warped at block scale and reaches a little past them, so the last word is the mask's.
        return Yardangs.of(model).strength(blockX,blockZ)<Yardangs.CLAIM;
    }
    /** Blocks of bench either side of the cut that the canyon's own biome takes. */
    public static final double RIM_STRIP=4.5;

    /** Whether a coarse cell is the head of a canyon: the locator's gate, one array lookup. */
    public boolean isHead(int cell) {return headCell[cell];}
    /** The canyon a head cell carries, or null where its walk made none. Built through the tile cache, so the locator
     *  and the generator share one object and one walk. */
    public Canyon canyonFromHead(int cell) {
        if(!headCell[cell]) return null;
        double[] b=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        double[] p=local(b[0],b[1]);
        if(p==null) return null;
        int face=(int)p[0];
        int tx=(int)Math.floor(p[1]/TILE),tz=(int)Math.floor(p[2]/TILE);
        for(var canyon:tileCanyons(face,tx,tz))
            if(Math.hypot(canyon.px[0]-p[1],canyon.pz[0]-p[2])<2) return canyon;
        return null;
    }
    /** Every canyon whose head lies within {@code radius} blocks of a world column: the locator's own walk. */
    public List<Canyon> nearby(double blockX,double blockZ,int radius) {
        double[] p=local(blockX,blockZ);
        if(p==null) return List.of();
        int face=(int)p[0];
        int tx=(int)Math.floor(p[1]/TILE),tz=(int)Math.floor(p[2]/TILE);
        int r=(int)Math.ceil(radius/(double)TILE);
        var out=new ArrayList<Canyon>();
        for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) out.addAll(tileCanyons(face,tx+dx,tz+dz));
        return out;
    }
}
