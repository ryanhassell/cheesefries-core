package org.realisticworldgen.surf;

/** R379. Everything about a stretch of coast that does not change from frame to frame, read once and kept.
 *
 *  The surf is expensive to think about and cheap to draw. Where the water is, how deep, how far from the shore, how
 *  exposed it is and how tall a wave standing on it can be are all fixed by the ground and the weather, not by the
 *  clock; only the phase of the wave moves. So all of it is computed here, over a square of world centred on the
 *  camera, and the drawing pass reads it and adds time.
 *
 *  What is in a cell:
 *  - DEPTH and the two heights: the render height of the water surface, and the top of the ground under it.
 *  - SHORE, a signed distance: how far to the nearest land across the water, negative on land for how far to the
 *    nearest water. This is the field everything about a coast is written in -- the surf zone is a band of it, the
 *    swash runs up the negative side of it, and its gradient is the direction the shore faces.
 *  - EXPOSURE, how much open water lies around and upwind: near nothing in a lagoon behind a bar, one on an
 *    ocean-facing beach. This is the number that makes a sheltered coast glassy and an exposed one loud without
 *    either being special-cased anywhere.
 *  - PHASE, per wave train, in radians. A crest is where phase + omega*t is a multiple of two pi, so a whole train of
 *    waves is one scalar field and one clock.
 *  - HEIGHT and BREAKING, per train: how tall the wave stands here after shoaling, and how far past the point it can
 *    stand up at all.
 *
 *  Held as parallel arrays rather than an object per cell: a quarter of a million cells of small records is a quarter
 *  of a million allocations on a thread the frame is waiting for. */
public final class SurfField {
    /** How far out from the shore the surf layer reaches, in blocks. Past this the swell layer carries on alone. */
    public static final float REACH=96;
    /** How far a fetch ray is followed, in blocks, and how many are cast. */
    static final int FETCH=96,RAYS=16;
    /** Fetch and exposure are properties of a stretch of coast, not of a block, so they are measured on this coarser
     *  lattice and read back bilinearly. Sixteen rays from every block would be the whole cost of the field. */
    static final int COARSE=8;

    public static final float[] PERIOD={5.4F,4.2F,3.3F,2.6F,2.0F};
    public static final int TRAINS=PERIOD.length,SWELL=0,SWELL2=1,WIND0=2;
    /** Each wind-sea band's angle off the wind, radians. The long band runs nearly with the wind and the short ones
     *  spread wider, which is how a real wind sea is spread. */
    static final float[] SPREAD={0,0,.24F,-.5F,.7F};
    /** The scale from a real wind sea's period to this world's, for the reason above. A sea that peaks at six seconds in
     *  the open ocean peaks at two and a half here. */
    public static final float TIME_SCALE=.42F;
    /** The fetch a ray that runs out of the field over deep water stands for, in metres: the ocean beyond the edge. */
    static final float OPEN_FETCH=150_000;
    /** Heights are capped here, in blocks, whatever the storm: past this a breaker is taller than anything a block beach
     *  can show, and the surf zone would be wider than the field. */
    static final float MAX_HEIGHT=3.2F;

    /** What the weather is doing to the sea, from outside: the wind here (metres a second, the vector it blows TOWARD)
     *  and the ocean's swell (its significant height in blocks, and the way the prevailing swell travels). The field
     *  chooses from these, and from the open water it can see, which way each train actually arrives. */
    public record Sea(float windX,float windZ,float swell,float swellX,float swellZ) {
        public float wind() {return (float)Math.hypot(windX,windZ);}
        /** The old single-direction form: a wind of {@code wind} running along {@code runX,runZ}, and a swell of the
         *  size that wind would leave on an ocean, travelling the same way. */
        public static Sea of(float runX,float runZ,float wind) {
            return new Sea(runX*wind,runZ*wind,.3F+1.1F*Math.min(1,wind/11F),runX,runZ);
        }
    }

    public static final byte WATER=1,SANDY=2,ROCKY=4,COVERED=8,UNLOADED=16;
    /** Height of a full water block's rendered surface above its own floor: vanilla's fluid height, not the whole
     *  block. The overlay is drawn a fraction above THIS, never at the block boundary, which is where a depth buffer
     *  would have something to argue with. */
    public static final float WATER_TOP=.875F;
    /** How far above the water the overlay is drawn: far enough that nothing z-fights, near enough that from a
     *  player's eye it is on the water rather than hovering over it. */
    public static final float LIFT=.035F;

    public final int originX,originZ,size,seaLevel;
    /** The direction the WIND blows toward, a unit vector, and its speed in metres (blocks) a second. */
    public final float runX,runZ;
    public final float windSpeed;
    /** The weather the field was built for. */
    public final Sea sea;
    /** Per train, the direction it TRAVELS in deep water (a unit vector), and how tall it stands over deep open water
     *  with nothing sheltering it: what a train is before any coast has done anything to it. */
    public final float[] dirX=new float[TRAINS],dirZ=new float[TRAINS],openHeight=new float[TRAINS];
    /** Water depth in blocks; zero on land and where nothing is loaded. */
    public final float[] depth;
    /** Render height of the water surface, and of the top face of the ground. */
    public final float[] surface,ground;
    /** Signed distance to the waterline: positive across water to the nearest land, negative on land. */
    public final float[] shore;
    /** Openness of the water around and upwind, 0..1. */
    public final float[] exposure;
    /** Per train, concatenated: train*cells + index. Phase is kept RELATIVE to the field's own corner and the corner's
     *  own phase is held apart in {@link #phaseBase}: a float holding twenty thousand radians resolves to a hundredth
     *  of one, which a mile from spawn is a crest that visibly stutters. */
    public final float[] phase,height,breaking;
    /** Wave STEEPNESS, height over length, per train. What a wave looks like from above is its steepness, not its
     *  height: a half-metre swell on a thirty-metre length is a sheet of glass, and the same half metre on an
     *  eight-metre one is a sea. Kept here because the length costs a handful of tanh and the drawing pass is per
     *  frame. */
    public final float[] steep;
    /** Local wavenumber in radians per block, per train. Kept so the drawing pass can widen a crest to at least the
     *  spacing it is sampling at: at four blocks a step a crest thirteen blocks long is three samples wide, and a
     *  thing sampled three times a cycle does not get quieter with distance, it crawls. */
    public final float[] wave;
    /** How much the crests are closing in at a cell, per train: above one where they converge on a headland, below
     *  it where they spread into a bay. Kept rather than thrown away after the height is worked out, because it is
     *  the field that says why one end of a beach is loud and the other is not. */
    public final float[] focus;
    /** The phase AT THE WATERLINE, carried inland unchanged, per train; on water it is the phase itself. A sheet of
     *  swash needs two clocks: where its own front has run to, and when the wave that threw it broke. */
    public final float[] landPhase;
    /** Rise over run of the ground, smoothed. One of the two things that bound a run-up. */
    public final float[] slope;
    /** How far up the beach this train's swash runs, in blocks, per train. Carried inland from the water that threw
     *  it, so a dry block knows the reach of the wave that is about to arrive on it without asking the sea again. */
    public final float[] runup;

    // ---------------------------------------------------------------- R396: what the water is DOING
    /** Unit vector down the flow. Zero where the water is not going anywhere. Readable by anything that needs to
     *  know which way a river runs at a block -- a fish holding station, a boat, a sound -- and not only by the
     *  drawing pass. */
    public final float[] flowX,flowZ;
    /** Slope of the WATER SURFACE, blocks of fall per block of travel. This is the one number a rapid is made of. */
    public final float[] fall;
    /** Speed down the flow in blocks a second, and the Froude number that goes with it. Below one the water is
     *  tranquil and a wave on it travels; above one it is shooting and a wave cannot go back upstream, which is what
     *  a tongue is and what makes a standing wave stand. */
    public final float[] speed,froude;
    /** How broken the water is, 0 to 1: a riffle is a scatter, a boulder rapid is white bank to bank. */
    public final float[] broken;
    /** How sheltered a place is, 0 to 1: the eddy behind a boulder, the slack at a bank. Foam gathers here, and so
     *  do fish. */
    public final float[] slack;
    /** The smooth fast water at the head of a drop, 0 to 1. The one part of a rapid with no foam on it, and the one
     *  a fish climbs. */
    public final float[] tongue;
    /** Rock standing in the water or just under it, 0 to 1, and how far downstream the nearest of it is in blocks
     *  (large where there is none). What a rapid breaks over. */
    public final float[] rock,behind;
    /** How far DOWNSTREAM the nearest rock is, in blocks. Where this is small and the water is already shooting,
     *  the flow is drawing itself into the smooth tongue that runs at the gap. */
    public final float[] ahead;
    /** Distance within this tread of level water to the riser BELOW it and from the riser ABOVE it, in blocks. A
     *  river in this game is a staircase: its treads are level, so the fall happens at the risers, and these two say
     *  where a block of water stands in relation to the nearest of them. */
    public final float[] toLip,fromLip;
    /** RL-3. The river's LIVE scale, one float per {@link #LIVE_BIN}-block bin of the field (196 bins for a 224 field),
     *  1 where the river has no flow sample. The client refreshes it each tick from the flow field's samples at each
     *  bin's river column; {@link RapidVoice} and the whitewater read it, and a field nobody refreshes stays at 1 so
     *  nothing changes. Bins are row-major, {@link #liveBins} to a row. */
    public final float[] live;
    public static final int LIVE_BIN=16;
    public final int liveBins;

    public final float[] phaseBase=new float[TRAINS];
    public final byte[] flags;
    /** The light over each column, as {@link SurfSampler#light} gives it. Read with the columns, off the render thread,
     *  so the sheet is lit per vertex from its own air and not by a lookup a frame. */
    public final short[] light;

    private SurfField(int originX,int originZ,int size,int seaLevel,Sea sea) {
        this.originX=originX;this.originZ=originZ;this.size=size;this.seaLevel=seaLevel;
        this.sea=sea;
        float w=sea.wind();
        this.windSpeed=w;
        if(w>1e-4F) {runX=sea.windX()/w;runZ=sea.windZ()/w;}
        else {float s=(float)Math.hypot(sea.swellX(),sea.swellZ());runX=s>1e-4F?sea.swellX()/s:1;runZ=s>1e-4F?sea.swellZ()/s:0;}
        int n=size*size;
        depth=new float[n];surface=new float[n];ground=new float[n];shore=new float[n];exposure=new float[n];
        phase=new float[n*TRAINS];height=new float[n*TRAINS];breaking=new float[n*TRAINS];
        focus=new float[n*TRAINS];steep=new float[n*TRAINS];wave=new float[n*TRAINS];
        landPhase=new float[n*TRAINS];runup=new float[n*TRAINS];slope=new float[n];
        flowX=new float[n];flowZ=new float[n];fall=new float[n];speed=new float[n];froude=new float[n];
        broken=new float[n];slack=new float[n];tongue=new float[n];rock=new float[n];behind=new float[n];ahead=new float[n];
        toLip=new float[n];fromLip=new float[n];
        liveBins=(size+LIVE_BIN-1)/LIVE_BIN;
        live=new float[liveBins*liveBins];
        java.util.Arrays.fill(live,1F);
        flags=new byte[n];light=new short[n];
    }
    /** The live scale at a block, 1 outside the field. */
    public float liveAt(int x,int z) {
        if(!holds(x,z)) return 1F;
        return live[((z-originZ)/LIVE_BIN)*liveBins+(x-originX)/LIVE_BIN];
    }
    /** Sets the live scale of the bin holding a block; ignored outside the field. */
    public void setLive(int x,int z,float scale) {
        if(holds(x,z)) live[((z-originZ)/LIVE_BIN)*liveBins+(x-originX)/LIVE_BIN]=scale;
    }
    public int index(int x,int z) {return (z-originZ)*size+(x-originX);}
    public boolean holds(int x,int z) {return x>=originX&&z>=originZ&&x<originX+size&&z<originZ+size;}
    public boolean water(int i) {return (flags[i]&WATER)!=0;}
    public int cells() {return size*size;}
    /** The flags of the cell nearest a point, for the two things that cannot be interpolated: sand or rock, roofed
     *  or open. UNLOADED outside the field. */
    public int flagsAt(float cx,float cz) {
        int x=Math.round(cx)-originX,z=Math.round(cz)-originZ;
        if(x<0||z<0||x>=size||z>=size) return UNLOADED;
        return flags[z*size+x];
    }

    /** Builds the field with one wind and a swell of the size it would leave, both along {@code runX,runZ}: the form
     *  the tests and the river preview use, where the weather is not the point. */
    public static SurfField build(SurfSampler sampler,int originX,int originZ,int size,int seaLevel,
                                  float runX,float runZ,float wind) {
        return build(sampler,originX,originZ,size,seaLevel,Sea.of(runX,runZ,wind));
    }
    /** Builds the field for the weather {@code sea}. */
    public static SurfField build(SurfSampler sampler,int originX,int originZ,int size,int seaLevel,Sea sea) {
        var f=new SurfField(originX,originZ,size,seaLevel,sea);
        f.scan(sampler);
        f.distances();
        f.slopes();
        float[] deep=f.openness();
        f.waves(deep);
        f.stream();
        return f;
    }

    /** Reads the columns. */
    private void scan(SurfSampler sampler) {
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x,wx=originX+x,wz=originZ+z;
            int w=sampler.waterTop(wx,wz),g=sampler.floorTop(wx,wz),bits=sampler.flags(wx,wz);
            if((bits&SurfSampler.UNLOADED)!=0||g==SurfSampler.NONE) {flags[i]=UNLOADED;surface[i]=Float.NaN;light[i]=-1;continue;}
            light[i]=(short)sampler.light(wx,wz);
            byte fl=0;
            if((bits&SurfSampler.SANDY)!=0) fl|=SANDY;
            if((bits&SurfSampler.ROCKY)!=0) fl|=ROCKY;
            if((bits&SurfSampler.COVERED)!=0) fl|=COVERED;
            ground[i]=g+1;
            if(w!=SurfSampler.NONE) {
                fl|=WATER;
                surface[i]=w+WATER_TOP;
                depth[i]=Math.max(0,surface[i]-(g+1));
            } else surface[i]=Float.NaN;
            flags[i]=fl;
        }
    }

    /** Signed distance to the waterline, by a two-pass chamfer. Exact enough: the 1/sqrt2 chamfer errs by under two
     *  percent, which at the scale a wave cares about is nothing, and it costs two passes rather than a queue. */
    private void distances() {
        int n=size*size;
        float[] toLand=new float[n],toWater=new float[n];
        final float BIG=1e9F,D=1.41421356F;
        for(int i=0;i<n;i++) {
            boolean w=(flags[i]&WATER)!=0,unloaded=(flags[i]&UNLOADED)!=0;
            // Unloaded ground is neither shore nor sea. Seeding it as land would draw a line of breakers along the
            // edge of the loaded world, which is the most obvious way a fake coast could give itself away.
            toLand[i]=unloaded||w?BIG:0;
            toWater[i]=unloaded||!w?BIG:0;
        }
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x;
            toLand[i]=lowest(toLand,i,x,z,D,true);toWater[i]=lowest(toWater,i,x,z,D,true);
        }
        for(int z=size-1;z>=0;z--) for(int x=size-1;x>=0;x--) {
            int i=z*size+x;
            toLand[i]=lowest(toLand,i,x,z,D,false);toWater[i]=lowest(toWater,i,x,z,D,false);
        }
        for(int i=0;i<n;i++) shore[i]=(flags[i]&WATER)!=0?Math.min(toLand[i],BIG):-Math.min(toWater[i],BIG);
    }
    /** How high the ground stands over the water beside it, and how steeply, and what water that is.
     *
     *  The slope that decides how far a sheet of swash runs is the MEAN one from the waterline to the point, not the
     *  local gradient of the ground there. Two reasons, and both of them were faults first. A beach made of whole
     *  blocks is a staircase, and a local gradient on a staircase is zero along a tread and one at a riser, which
     *  drew the swash line as concentric rings, one ring per step of the sand. And a gradient taken across the
     *  waterline is half sea bed, so a vertical cliff measured as a gentle beach and threw a ten-block sheet of
     *  water horizontally along the top of the sea.
     *
     *  So the water's own surface is carried inland first -- which also means a lake at its own level is measured
     *  against ITS water and not against the sea -- and the slope is the rise over that, over the run to it. */
    private void slopes() {
        int n=size*size;
        for(int i=0;i<n;i++) if((flags[i]&WATER)==0) surface[i]=Float.NaN;
        for(int round=0;round<2;round++) for(int pass=0;pass<4;pass++) {
            boolean backX=(pass&1)!=0,backZ=(pass&2)!=0;
            for(int zi=0;zi<size;zi++) {
                int z=backZ?size-1-zi:zi;
                for(int xi=0;xi<size;xi++) {
                    int x=backX?size-1-xi:xi,i=z*size+x;
                    if((flags[i]&WATER)!=0||shore[i]<-(SurfLook.SWASH+6)) continue;
                    float best=-1e9F;int from=-1;
                    for(int e=0;e<8;e++) {
                        int nx=x+DX[e],nz=z+DZ[e];
                        if(nx<0||nz<0||nx>=size||nz>=size) continue;
                        int j=nz*size+nx;
                        if(Float.isNaN(surface[j])) continue;
                        if(shore[j]>best) {best=shore[j];from=j;}
                    }
                    if(from>=0&&(Float.isNaN(surface[i])||best>shore[i])) surface[i]=surface[from];
                }
            }
        }
        for(int i=0;i<n;i++) {
            if((flags[i]&WATER)!=0||Float.isNaN(surface[i])) {slope[i]=Float.NaN;continue;}
            slope[i]=Math.max(.05F,Math.min(1.4F,(ground[i]-surface[i])/Math.max(1,-shore[i])));
        }
        // Wet cells get the slope of the beach beside them, so a vertex sitting on the waterline reads four cells
        // that agree rather than three and a hole.
        for(int round=0;round<2;round++) {
            float[] was=slope.clone();
            for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
                int i=z*size+x;
                if(!Float.isNaN(was[i])) continue;
                float sum=0;int found=0;
                for(int e=0;e<8;e++) {
                    int nx=x+DX[e],nz=z+DZ[e];
                    if(nx<0||nz<0||nx>=size||nz>=size||Float.isNaN(was[nz*size+nx])) continue;
                    sum+=was[nz*size+nx];found++;
                }
                if(found>0) slope[i]=sum/found;
            }
        }
        for(int i=0;i<n;i++) if(Float.isNaN(slope[i])) slope[i]=.2F;
    }

    private float lowest(float[] d,int i,int x,int z,float diag,boolean forward) {
        float best=d[i];
        int s=forward?1:-1,zz=z-s;
        if(x-s>=0&&x-s<size) best=Math.min(best,d[i-s]+1);
        if(zz>=0&&zz<size) {
            int j=i-s*size;
            best=Math.min(best,d[j]+1);
            if(x-1>=0) best=Math.min(best,d[j-1]+diag);
            if(x+1<size) best=Math.min(best,d[j+1]+diag);
        }
        return best;
    }

    /** How much open water lies around a place, measured on the coarse lattice and read back bilinearly.
     *
     *  Two numbers come out of the same rays. SWELL openness counts every direction, and stands for the sea that
     *  arrives from somewhere else -- it is what makes an ocean-facing beach loud on a windless morning. WIND fetch
     *  counts only the upwind arc, and stands for the sea the wind raises here -- it is what makes a big lake rough in
     *  a gale and a lagoon glassy in the same gale. A ray stops at land, and stops where the water it crosses is too
     *  shallow to carry a wave, which is what makes the water behind a bar sheltered rather than open. */
    /** R396. What the water is doing: which way it goes, how fast, how broken, and where it is sheltered.
     *
     *  The client cannot ask the planet model where it put a rapid, and it does not need to. Everything a rapid IS is
     *  visible in the blocks -- but not in the way a first reading suggests, and getting that wrong is most of the
     *  work.
     *
     *  A RIVER IN THIS GAME IS A STAIRCASE. Its surface is whole blocks, so it is flat for a stretch and then drops a
     *  block: flat for fifty blocks in a riffle, flat for three in a drop. Two things follow, and they are the two
     *  things this whole stage is built on.
     *
     *  First, the gradient of a reach is THE LENGTH OF ITS TREADS and cannot be read with any fixed window -- a
     *  window that can see a fifty-block tread has smeared a three-block one into nothing. So the tread is measured
     *  directly: how far, within this same level of water, to the riser below and to the riser above. One block of
     *  fall over that length is the slope, exactly, at every scale.
     *
     *  Second, and less obvious: within a tread the water surface is LEVEL, so hydraulically the water there is not
     *  falling at all. All of the fall happens at the risers. So the whitewater is not spread evenly down a reach in
     *  proportion to its average slope -- it is AT the risers and just below them, and a reach reads as continuously
     *  white only because its risers are close together. That is why a riffle is a scatter of broken water and a
     *  steep rapid is white bank to bank, and neither of those is written down anywhere.
     *
     *  And the third thing a rapid is made of is rock, which is found by RELIEF and not by depth. There is no such
     *  thing as awash water in a block world: the shallowest column that holds water at all holds a whole block of
     *  it. A boulder is a lump standing out of the bed around it, whether the water still covers it or not.
     *
     *  It runs on rivers and leaves the sea alone, and by arithmetic rather than by a rule: the sea's surface is one
     *  level everywhere, so it has no risers, so it has no tread length, so nothing here draws anything on it. */
    private void stream() {
        int n=size*size;
        final float BIG=1e9F;
        boolean risers=false;
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x;
            toLip[i]=BIG;fromLip[i]=BIG;
            if((flags[i]&WATER)==0) continue;
            boolean lower=false,higher=false;
            for(int e=0;e<8;e++) {
                int nx=x+DX[e],nz=z+DZ[e];
                if(nx<0||nz<0||nx>=size||nz>=size) continue;
                int j=nz*size+nx;
                if((flags[j]&WATER)!=0) {
                    if(surface[j]<surface[i]-.1F) lower=true;
                    else if(surface[j]>surface[i]+.1F) higher=true;
                // A dry lip the water is about to fall over -- but it has to be a REAL drop. At six tenths of a
                // block this fired on every beach in the world, because the sand beside the sea is a fraction below
                // the water surface, and the whole shoreline of every ocean came out as running water.
                } else if(ground[j]<surface[i]-1.2F) lower=true;
            }
            if(lower) {toLip[i]=0;risers=true;}
            if(higher) fromLip[i]=0;
        }
        // A field with no riser anywhere in it is the sea, or a lake, or a pond: all of it standing at one level.
        // Nothing below has anything to say about water that is not going anywhere, and the two distance transforms
        // are four passes over the whole field, so this is where a coast leaves.
        if(!risers) return;
        tread(toLip);tread(fromLip);
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x;
            if((flags[i]&WATER)==0) continue;
            float d=toLip[i],u=fromLip[i];
            // A tread with only one riser in reach -- the top one of a river, the last one before the sea, one that
            // runs off the edge of the field -- is taken to be as long on the side that cannot be seen as on the
            // side that can.
            float length=d<BIG&&u<BIG?d+u+1:d<BIG?2*d+1:u<BIG?2*u+1:BIG;
            fall[i]=length>=BIG?0:1/Math.max(1.5F,length);
            float gx=slopeOf(toLip,i,x,z,1),gz=slopeOf(toLip,i,x,z,size);
            float len=(float)Math.sqrt(gx*gx+gz*gz);
            if(len>1e-5F) {flowX[i]=-gx/len;flowZ[i]=-gz/len;}
        }
        // EVERYTHING PAST HERE IS BOUNDED TO THE RUNNING WATER. Most of the water in most fields is the sea, which
        // is one level everywhere, so it has no risers and no gradient and nothing below can have anything to say
        // about it -- but the loops below are eight and sixteen neighbours deep, and run over the whole field they
        // cost as much again as the rest of the build put together. On a coast with no river in it this returns
        // here, having done four passes; on one with a river it works over the river and a margin round it.
        int loX=size,hiX=-1,loZ=size,hiZ=-1;
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            if(fall[z*size+x]<MIN_FALL) continue;
            if(x<loX) loX=x;
            if(x>hiX) hiX=x;
            if(z<loZ) loZ=z;
            if(z>hiZ) hiZ=z;
        }
        if(hiX<0) return;
        loX=Math.max(1,loX-WORKING);hiX=Math.min(size-2,hiX+WORKING);
        loZ=Math.max(1,loZ-WORKING);hiZ=Math.min(size-2,hiZ+WORKING);
        // The direction is carried into slack water by its neighbours, weighted by how sure each of them is. A pool
        // between two rapids has no gradient of its own and the river still goes somewhere through it -- and a fish
        // holding in that pool needs to know which way is upstream as much as one in the rapid does.
        for(int round=0;round<5;round++) {
            float[] wasX=flowX.clone(),wasZ=flowZ.clone(),wasFall=fall.clone();
            for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
                int i=z*size+x;
                if((flags[i]&WATER)==0) continue;
                float w0=wasFall[i]*40+.3F;
                float sx=wasX[i]*w0,sz=wasZ[i]*w0;
                for(int e=0;e<8;e++) {
                    int j=(z+DZ[e])*size+x+DX[e];
                    if((flags[j]&WATER)==0) continue;
                    float w=wasFall[j]*40+.04F;
                    sx+=wasX[j]*w;sz+=wasZ[j]*w;
                }
                float len=(float)Math.sqrt(sx*sx+sz*sz);
                if(len>1e-5F) {flowX[i]=sx/len;flowZ[i]=sz/len;}
            }
        }
        byte[] isle=islands(loX,hiX,loZ,hiZ);
        // ROCK, by relief. A boulder is ground standing out of the bed around it; how much water is over it decides
        // whether it throws spray or only breaks the water, not whether it is there.
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int i=z*size+x;
            if((flags[i]&UNLOADED)!=0) continue;
            boolean wet=(flags[i]&WATER)!=0;
            if(!wet&&shore[i]<-2.5F) continue;
            float lowest=Float.MAX_VALUE;int wetSides=0,lower=0;
            for(int e=0;e<16;e++) {
                int nx=x+RING_X[e],nz=z+RING_Z[e];
                if(nx<0||nz<0||nx>=size||nz>=size) continue;
                int j=nz*size+nx;
                if((flags[j]&WATER)==0) continue;
                wetSides++;
                lowest=Math.min(lowest,ground[j]);
                if(ground[j]<ground[i]-.4F) lower++;
            }
            if(wetSides<4||lowest>1e8F) continue;
            // A boulder is a LOCAL MAXIMUM, not merely high ground. Relief alone read the channel's own banks as
            // boulders -- the bed of a river rises to either side of its thalweg, so every cell near a bank stands a
            // block over the deepest thing near it -- and the river came out lined with rock down both edges. A
            // boulder is higher than the bed on MOST sides of it; a bank is higher on one side and lower on the other.
            float share=lower/(float)wetSides;
            rock[i]=SurfWaves.step(.45F,1.7F,ground[i]-lowest)*SurfWaves.step(.55F,.82F,share);
            // A dry lump with water all round it is a boulder whatever its relief says -- but it has to be all
            // round it. Counting the two-block ring alone let the first terrace of the bank qualify, and a river
            // came out with a white kerb up both sides of it.
            if(!wet) {
                int touching=0;
                for(int e=0;e<8;e++) {
                    int nx=x+DX[e],nz=z+DZ[e];
                    if(nx<0||nz<0||nx>=size||nz>=size) continue;
                    if((flags[nz*size+nx]&WATER)!=0) touching++;
                }
                // An island's cells are decided by the island rule below, whole, and not one cell at a time.
                if(isle[i]==0) {
                    if(touching>=5&&wetSides>=10) rock[i]=Math.max(rock[i],.75F);
                    else if(touching<4) rock[i]=0;
                }
            }
        }
        // RL-3, ISLAND ROCK. A group of dry cells with water on every side is a boulder or a bar standing in the river,
        // and it is rock all through: its rim takes the water's hit and its middle stands behind the rim. Holes,
        // standing waves and an eddy now form behind a six-block boulder and not only behind a one-block one.
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int i=z*size+x;
            if(isle[i]==0) continue;
            rock[i]=Math.max(rock[i],isle[i]==1?ISLAND_RIM:ISLAND_MIDDLE);
        }
        // How far the nearest rock is up the flow and down it. Everything a boulder does to the water is a function
        // of that one distance: a hole right behind it, an eddy behind the hole, and slack water in the eddy where
        // foam collects and a fish can stop swimming.
        java.util.Arrays.fill(behind,WAKE+1);
        java.util.Arrays.fill(ahead,WAKE+1);
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int i=z*size+x;
            if((flags[i]&WATER)==0||flowX[i]==0&&flowZ[i]==0) continue;
            for(int step=1;step<=WAKE;step++) {
                int bx=x-Math.round(flowX[i]*step),bz=z-Math.round(flowZ[i]*step);
                if(bx<0||bz<0||bx>=size||bz>=size) break;
                if(rock[bz*size+bx]>.4F) {behind[i]=step;break;}
            }
            for(int step=1;step<=WAKE;step++) {
                int fx=x+Math.round(flowX[i]*step),fz=z+Math.round(flowZ[i]*step);
                if(fx<0||fz<0||fx>=size||fz>=size) break;
                if(rock[fz*size+fx]>.4F) {ahead[i]=step;break;}
            }
        }
        // The tread slope is smoothed a little down the river. One short tread between two long ones -- the last
        // three blocks of a pool before it spills -- is a real steepening, but it is not a rapid, and unsmoothed it
        // put a band of white across the outlet of every pool in the world.
        for(int round=0;round<3;round++) {
            float[] was=fall.clone();
            for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
                int i=z*size+x;
                if((flags[i]&WATER)==0) continue;
                float sum=was[i]*2;int found=2;
                for(int e=0;e<8;e++) {
                    int j=(z+DZ[e])*size+x+DX[e];
                    if((flags[j]&WATER)==0) continue;
                    sum+=was[j];found++;
                }
                fall[i]=sum/found;
            }
        }
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int i=z*size+x;
            if((flags[i]&WATER)==0) continue;
            float d=Math.max(.06F,depth[i]),s=fall[i];
            if(s<MIN_FALL) {speed[i]=0;froude[i]=0;continue;}
            // Manning, with JARRETT's roughness for steep streams rather than a constant. A constant n is a
            // lowland-river number and it says a six-per-cent boulder creek runs at nine metres a second, which is
            // faster than anything in a river ever moves; the real thing is rough in proportion to its own steepness,
            // because what makes it rough is the same rock that makes it steep.
            float carry=Math.min(d,1.8F);
            float n1=(float)(.32*Math.pow(s,.38)*Math.pow(carry,-.16))*(.85F+.5F*roughness(i));
            n1=Math.max(.030F,Math.min(.22F,n1));
            float uniform=(float)(Math.pow(carry,2/3.)*Math.sqrt(s)/n1);
            // On a LEVEL tread the water is not falling; the fall is all at the risers. So the reach speed is what
            // the water does near one, and far from any -- the middle of a long pool -- it is ponded and drifts.
            float near=SurfWaves.step(15,2.5F,Math.min(toLip[i],fromLip[i]));
            float glide=.35F+1.1F*SurfWaves.step(.004F,.035F,s);
            speed[i]=Math.min(6.5F,Math.max(glide,uniform*(.25F+.75F*near)));
            froude[i]=speed[i]/(float)Math.sqrt(SurfWaves.G*d);
        }
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int i=z*size+x;
            if((flags[i]&WATER)==0) continue;
            // WHITE WATER AT THE RISERS. A tread is level, so the water is only falling where the steps are; what
            // makes a reach read as continuously white is its risers being close together, not its average slope.
            float below=SurfWaves.step(5.5F,0,fromLip[i]);
            float riser=below*SurfWaves.step(.3F,1.6F,depth[i]);
            // A boulder breaks water that no riser would: right behind one there is a hole whatever the reach is
            // doing, which is why a riffle reads as a SCATTER of broken water rather than as a faint wash.
            float hole=behind[i]<=2.4F?SurfWaves.step(2.4F,.6F,behind[i])*SurfWaves.step(.9F,2.4F,speed[i]):0;
            // And the reach itself, so a steep stretch is livelier between its features than a flat one.
            float wash=SurfWaves.step(.015F,.075F,fall[i])*1.7F;
            // And water breaking OVER a rock it is still covering, which is most of what a shallow riffle is.
            float over=rock[i]*SurfWaves.step(.9F,2.4F,speed[i]);
            // The three of them ADD, softly. A steep boulder rapid is a place where the risers are close, the rock
            // is thick and the reach is steep ALL AT ONCE, and taking the largest of the three left it at half white
            // when R396 asks for white from bank to bank; a riffle has only one of the three and stays a scatter.
            broken[i]=1-(float)Math.exp(-(riser*1.5F+hole*1.8F+over*1.4F+wash));
            // Slack: the eddy behind a boulder past the hole, and the dead water at a bank. Both are places the flow
            // is not going anywhere much, foam gathers, and a fish can stop swimming.
            float eddy=behind[i]>2.4F&&behind[i]<=WAKE?SurfWaves.step(2.4F,3.6F,behind[i])*SurfWaves.step(WAKE,3.8F,behind[i]):0;
            float bank=SurfWaves.step(2.8F,.8F,shore[i])*SurfWaves.step(.03F,.006F,fall[i]);
            slack[i]=Math.min(1,Math.max(eddy,bank*.75F));
            // THE TONGUE. Just above a riser the water is not breaking, it is gathering: the whole width of the
            // reach drawing itself into the deepest line over the lip, smooth and quick, with the broken water
            // starting below. It is a V because the shallow water at the sides breaks and the middle does not, so
            // it is written on the distance to the bank as well as the distance to the lip.
            tongue[i]=SurfWaves.step(10F,1F,toLip[i])*SurfWaves.step(.42F,.9F,froude[i])
                    *SurfWaves.step(1.4F,3.4F,shore[i])*(1-SurfWaves.step(.4F,1.4F,rock[i]));
            broken[i]*=1-.8F*tongue[i];
        }
        // The rock itself is given the water's numbers. A boulder is a DRY block, so it has no speed and no flow of
        // its own, and the two things that have to be drawn on it -- the water washing over the awash ones, and the
        // spray where the flow hits the standing ones -- both need to know what the river beside it is doing.
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int i=z*size+x;
            if((flags[i]&WATER)!=0||rock[i]<=0) continue;
            float sx=0,sz=0,best=0,loud=0;
            for(int e=0;e<8;e++) {
                int j=(z+DZ[e])*size+x+DX[e];
                if((flags[j]&WATER)==0) continue;
                if(speed[j]>best) {best=speed[j];sx=flowX[j];sz=flowZ[j];}
                loud=Math.max(loud,broken[j]);
            }
            speed[i]=best;flowX[i]=sx;flowZ[i]=sz;broken[i]=Math.max(broken[i],loud);
            froude[i]=best/(float)Math.sqrt(SurfWaves.G*.9F);
        }
        // Two rounds of carrying the broken water downstream: what a rapid throws does not stop at its last step, it
        // runs on into the pool below and dies there.
        for(int round=0;round<2;round++) {
            float[] was=broken.clone();
            for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
                int i=z*size+x;
                if((flags[i]&WATER)==0) continue;
                int ux=x-Math.round(flowX[i]*2),uz=z-Math.round(flowZ[i]*2);
                if(ux<0||uz<0||ux>=size||uz>=size) continue;
                broken[i]=Math.max(was[i],was[uz*size+ux]*.66F);
            }
        }
    }
    /** Rock of an island's rim and of its inside. */
    static final float ISLAND_RIM=.75F,ISLAND_MIDDLE=.5F;
    /** The largest group of dry cells that is still an island; a bigger one is land. */
    static final int ISLAND_MAX=48;
    /** RL-3. Groups the dry cells of the running-water box into 4-connected components, flood fill bounded at
     *  {@link #ISLAND_MAX} cells, and marks an island's cells: 1 for a rim cell (a 4-neighbour is water), 2 for an inside
     *  cell. An island is a component of two or more cells whose every outside 4-neighbour is WATER; a single cell
     *  keeps the old touching rule, and a component that meets an unloaded cell, the field's edge or ground already
     *  seen as land is land. */
    private byte[] islands(int loX,int hiX,int loZ,int hiZ) {
        byte[] isle=new byte[size*size],seen=new byte[size*size];
        int[] queue=new int[ISLAND_MAX];
        for(int z=loZ;z<=hiZ;z++) for(int x=loX;x<=hiX;x++) {
            int start=z*size+x;
            if(seen[start]!=0||(flags[start]&(WATER|UNLOADED))!=0) continue;
            int head=0,tail=0;
            queue[tail++]=start;seen[start]=3;
            boolean island=true;
            while(head<tail) {
                int c=queue[head++],cx=c%size,cz=c/size;
                for(int e=0;e<4;e++) {
                    int nx=cx+DX[e],nz=cz+DZ[e];
                    if(nx<0||nz<0||nx>=size||nz>=size) {island=false;continue;}
                    int j=nz*size+nx;
                    if((flags[j]&WATER)!=0) continue;
                    if((flags[j]&UNLOADED)!=0||seen[j]==1||seen[j]==2) {island=false;continue;}
                    if(seen[j]==3) continue;
                    if(tail>=ISLAND_MAX) {island=false;continue;}
                    seen[j]=3;queue[tail++]=j;
                }
            }
            byte state=(byte)(island?2:1);
            for(int k=0;k<tail;k++) seen[queue[k]]=state;
            if(!island||tail<2) continue;
            for(int k=0;k<tail;k++) {
                int c=queue[k],cx=c%size,cz=c/size;
                boolean rim=false;
                for(int e=0;e<4;e++) if((flags[(cz+DZ[e])*size+cx+DX[e]]&WATER)!=0) rim=true;
                isle[c]=(byte)(rim?1:2);
            }
        }
        return isle;
    }
    /** The sixteen cells of a two-block ring, for reading the bed a boulder is standing out of. */
    private static final int[] RING_X={2,2,2,1,0,-1,-2,-2,-2,-2,-2,-1,0,1,2,2},
                               RING_Z={0,1,2,2,2,2,2,1,0,-1,-2,-2,-2,-2,-2,-1};

    /** A chamfer distance within ONE tread: it does not cross a riser, so what it measures is the length of the
     *  water that is standing at this one level and not the length of the river. */
    private void tread(float[] d) {
        final float DIAG=1.41421356F;
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) treadStep(d,x,z,true,DIAG);
        for(int z=size-1;z>=0;z--) for(int x=size-1;x>=0;x--) treadStep(d,x,z,false,DIAG);
    }
    private void treadStep(float[] d,int x,int z,boolean forward,float diag) {
        int i=z*size+x;
        if((flags[i]&WATER)==0) return;
        float best=d[i];
        int s=forward?1:-1,zz=z-s;
        if(x-s>=0&&x-s<size&&same(i,i-s)) best=Math.min(best,d[i-s]+1);
        if(zz>=0&&zz<size) {
            int j=i-s*size;
            if(same(i,j)) best=Math.min(best,d[j]+1);
            if(x-1>=0&&same(i,j-1)) best=Math.min(best,d[j-1]+diag);
            if(x+1<size&&same(i,j+1)) best=Math.min(best,d[j+1]+diag);
        }
        d[i]=best;
    }
    private boolean same(int a,int b) {return (flags[b]&WATER)!=0&&Math.abs(surface[a]-surface[b])<.1F;}
    /** A central difference of a tread distance, falling back to the centre where a neighbour is on another tread. */
    private float slopeOf(float[] d,int i,int x,int z,int stride) {
        int lo=i-stride,hi=i+stride;
        boolean okLo=(stride==1?x>0:z>0)&&same(i,lo)&&d[lo]<1e8F;
        boolean okHi=(stride==1?x<size-1:z<size-1)&&same(i,hi)&&d[hi]<1e8F;
        float here=d[i]<1e8F?d[i]:0;
        float a=okLo?d[lo]:here,b=okHi?d[hi]:here;
        return (b-a)/(okLo&&okHi?2:1);
    }

    /** Below this slope the water is not running: the sea, a lake, a pool. */
    public static final float MIN_FALL=.0016F;
    /** How far past the running water the stream stage keeps working, in blocks: a margin for the boulders on the
     *  bank and the eddies against it. */
    static final int WORKING=10;
    /** How far downstream a boulder is felt, in blocks. */
    static final float WAKE=6;
    /** The water surface at a cell, or the caller's own where nothing is known: the land beside a river is filled
     *  with the surface of the water it belongs to, so the cross-channel gradient is zero and what is left is the
     *  gradient down the river, which is the thing being measured. */
    private float level(int x,int z,float fallback) {
        if(x<0||z<0||x>=size||z>=size) return fallback;
        float v=surface[z*size+x];
        return Float.isNaN(v)?fallback:v;
    }
    /** How rough the bed is under a cell, 0 to 1: how far the ground varies about it, plus any rock standing in it. */
    private float roughness(int i) {
        int x=i%size,z=i/size;
        float lo=Float.MAX_VALUE,hi=-Float.MAX_VALUE,stood=0;
        for(int e=0;e<8;e++) {
            int nx=x+DX[e],nz=z+DZ[e];
            if(nx<0||nz<0||nx>=size||nz>=size) continue;
            int j=nz*size+nx;
            lo=Math.min(lo,ground[j]);hi=Math.max(hi,ground[j]);
            stood=Math.max(stood,rock[j]);
        }
        if(lo>hi) return 0;
        return Math.min(1,(hi-lo)/2.5F*.7F+stood*.6F);
    }

    /** Which way each train arrives, and how tall it stands over deep water at every cell before any bottom is felt.
     *
     *  Sixteen rays from every point of a coarse lattice, each followed across water until it meets land, meets a sill
     *  too shallow to carry a swell, or runs out of the field over open water. Out of the same rays:
     *
     *  - WHICH WAY THE SWELL COMES FROM. Seen from the coast, the directions that run furthest over deep water are where
     *    a swell can arrive from. The primary swell comes from the most open of them, pulled toward the way the
     *    planet's own weather sends swell; the secondary from the most open quarter well away from the first. So the
     *    swell always comes in off the sea and never off the land, whichever way the wind happens to be blowing.
     *  - HOW MUCH SWELL REACHES A POINT: the openness of the arc it comes from. A bay facing away from the swell gets
     *    what refraction and diffraction bend into it and no more; the lagoon behind a bar gets nothing, because no
     *    ray that ends in two metres of water brought a swell.
     *  - THE WIND SEA: the height and period JONSWAP gives the local wind over the fetch each UPWIND ray measures, a
     *    ray that runs out of the field over deep water standing for the ocean past it. A lake is ripples in a gale and
     *    a coast with the wind blowing off the land is flat in it, and the same line makes both.
     *
     *  Returns the deep-water height per train per cell, {@code train*cells+index}; {@link #waves} shoals it. */
    private float[] openness() {
        int c=(size+COARSE-1)/COARSE+1,cc=c*c,n=size*size;
        float[] swell=new float[cc],windSea=new float[cc];
        float[] runs=new float[cc*RAYS],fetch=new float[cc*RAYS];
        boolean[] known=new boolean[cc];
        float[] ux=new float[RAYS],uz=new float[RAYS],toward=new float[RAYS];
        for(int r=0;r<RAYS;r++) {double a=2*Math.PI*r/RAYS;ux[r]=(float)Math.cos(a);uz[r]=(float)Math.sin(a);}
        float[] sorted=new float[RAYS];
        int coast=0;
        for(int cz=0;cz<c;cz++) for(int cx=0;cx<c;cx++) {
            int x=Math.min(size-1,cx*COARSE),z=Math.min(size-1,cz*COARSE),i=z*size+x,k=cz*c+cx;
            if((flags[i]&WATER)==0) continue;
            known[k]=true;
            float up=0,upWeight=0;
            for(int r=0;r<RAYS;r++) {
                float dx=ux[r],dz=uz[r],run=0,ends=99;
                boolean out=false;
                for(int t=4;t<=FETCH;t+=4) {
                    int sx=x+Math.round(dx*t),sz=z+Math.round(dz*t);
                    if(sx<0||sz<0||sx>=size||sz>=size) {run=t;out=true;break;}
                    int j=sz*size+sx;
                    if((flags[j]&WATER)==0) break;
                    // A SILL stops the ray; the shallows a beach makes of its own foreshore do not. Without the
                    // twelve-block grace a point five blocks off an ocean beach measured itself as sheltered as a
                    // lagoon, because the first thing every seaward ray crossed was its own shore.
                    if(t>12&&depth[j]<1.5F) break;
                    run=t;ends=depth[j];
                    if(t==FETCH) out=true;
                }
                // Where the ray ENDS decides whether it brought a swell or only a ripple. A lagoon can be a hundred
                // blocks long and is still a lagoon: the wind raises its own small sea down it, but no ocean swell
                // ever crossed three metres of water to get there, and without this a long lagoon read as an ocean.
                runs[k*RAYS+r]=run*SurfWaves.step(2.5F,8F,ends);
                fetch[k*RAYS+r]=out?OPEN_FETCH:Math.max(2,run);
                float w=-(dx*runX+dz*runZ);
                if(w>0) {up+=run*w;upWeight+=w;}
            }
            // The most open quarter of the horizon, not the average of it. Half the sky at any beach is the beach,
            // so an average can never tell an open coast from a cove; what a coast is exposed TO is the widest water
            // it can see, and a wave arriving down that quarter does not care that the rest is land.
            System.arraycopy(runs,k*RAYS,sorted,0,RAYS);
            java.util.Arrays.sort(sorted);
            float best=0;
            for(int r=RAYS-4;r<RAYS;r++) best+=sorted[r];
            swell[k]=best/(4*FETCH);
            windSea[k]=upWeight>0?up/upWeight/FETCH:0;
            if(shore[i]<48) {coast++;for(int r=0;r<RAYS;r++) toward[r]+=runs[k*RAYS+r];}
        }
        chooseSwell(ux,uz,toward,coast);
        for(int t=WIND0;t<TRAINS;t++) {
            float a=SPREAD[t],cs=(float)Math.cos(a),sn=(float)Math.sin(a);
            dirX[t]=runX*cs-runZ*sn;dirZ[t]=runX*sn+runZ*cs;
        }
        // Heights on the lattice, per train.
        float[] deep=new float[TRAINS*cc];
        float[] share=new float[TRAINS];
        float wind=windSpeed;
        for(int k=0;k<cc;k++) {
            if(!known[k]) continue;
            for(int t=SWELL;t<WIND0;t++) {
                // The arc the swell comes from, weighted hard toward its own direction.
                float open=0,weight=0;
                for(int r=0;r<RAYS;r++) {
                    float w=-(ux[r]*dirX[t]+uz[r]*dirZ[t]);
                    if(w<=0) continue;
                    w*=w;w*=w;
                    open+=w*runs[k*RAYS+r];weight+=w;
                }
                open=weight>0?open/weight/FETCH:0;
                // A floor from the most open quarter: some of any swell is bent round into the lee of anything, and
                // arrives there smaller.
                float reach=Math.max(SurfWaves.step(.05F,.75F,open),.22F*SurfWaves.step(.16F,.80F,swell[k]));
                deep[t*cc+k]=sea.swell()*(t==SWELL?.85F:.5F)*reach;
            }
            // The wind sea over the fetch each upwind ray measures.
            float hs=0,tp=0,weight=0;
            for(int r=0;r<RAYS;r++) {
                float w=-(ux[r]*runX+uz[r]*runZ);
                if(w<=0) continue;
                w*=w;
                float f=fetch[k*RAYS+r];
                hs+=w*SurfWaves.windSeaHeight(wind,f);tp+=w*SurfWaves.windSeaPeriod(wind,f);weight+=w;
            }
            if(weight>0) {hs/=weight;tp/=weight;}
            windBands(Math.min(MAX_HEIGHT,hs),tp*TIME_SCALE,share);
            for(int t=WIND0;t<TRAINS;t++) deep[t*cc+k]=share[t];
        }
        // And over open water with nothing in the way, for whatever draws the sea past the edge of this field.
        openHeight[SWELL]=sea.swell()*.85F;openHeight[SWELL2]=sea.swell()*.5F;
        windBands(Math.min(MAX_HEIGHT,SurfWaves.windSeaHeight(wind,OPEN_FETCH)),
                SurfWaves.windSeaPeriod(wind,OPEN_FETCH)*TIME_SCALE,share);
        for(int t=WIND0;t<TRAINS;t++) openHeight[t]=share[t];
        // The land needs a value too -- the swash that runs up a beach is as loud as the sea that threw it -- so dry
        // lattice points take the sea's, spread inland a few rounds. Without this the overlay on the sand would fade
        // to nothing a block above the waterline, which is the one place it must not.
        for(int round=0;round<4;round++) {
            boolean[] next=known.clone();
            for(int cz=0;cz<c;cz++) for(int cx=0;cx<c;cx++) {
                int k=cz*c+cx;
                if(known[k]) continue;
                float s=0,w=0;int found=0;
                float[] d=new float[TRAINS];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int nx=cx+dx,nz=cz+dz;
                    if(nx<0||nz<0||nx>=c||nz>=c||!known[nz*c+nx]) continue;
                    int m=nz*c+nx;
                    s+=swell[m];w+=windSea[m];found++;
                    for(int t=0;t<TRAINS;t++) d[t]+=deep[t*cc+m];
                }
                if(found>0) {
                    swell[k]=s/found;windSea[k]=w/found;next[k]=true;
                    for(int t=0;t<TRAINS;t++) deep[t*cc+k]=d[t]/found;
                }
            }
            known=next;
        }
        float[] out=new float[TRAINS*n];
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            float fx=(float)x/COARSE,fz=(float)z/COARSE;
            int x0=Math.min(c-1,(int)fx),z0=Math.min(c-1,(int)fz),x1=Math.min(c-1,x0+1),z1=Math.min(c-1,z0+1);
            float tx=fx-x0,tz=fz-z0;
            int a=z0*c+x0,b=z0*c+x1,d=z1*c+x0,e=z1*c+x1,i=z*size+x;
            float s=mix(mix(swell[a],swell[b],tx),mix(swell[d],swell[e],tx),tz);
            float w=mix(mix(windSea[a],windSea[b],tx),mix(windSea[d],windSea[e],tx),tz);
            // Half the horizon at a beach is the beach, so a fully open coast never reads much above 0.45 raw. The
            // curve is steep on purpose: sheltered has to mean sheltered, not merely quieter.
            float swellPart=SurfWaves.step(.16F,.80F,s),windPart=SurfWaves.step(.08F,.60F,w);
            exposure[i]=Math.min(1,.70F*swellPart*swellPart+.50F*windPart*windSpeed/9F);
            // Swell is the SEA's: a lake standing above sea level has none, however big it is.
            boolean sea=Math.abs(surface[i]-(seaLevel+WATER_TOP))<.5F||(flags[i]&WATER)==0;
            for(int t=0;t<TRAINS;t++) {
                int o=t*cc;
                float v=mix(mix(deep[o+a],deep[o+b],tx),mix(deep[o+d],deep[o+e],tx),tz);
                out[t*n+i]=t<WIND0&&!sea?0:v;
            }
        }
        return out;
    }

    /** The primary and secondary swell directions. {@code toward[r]} is how far the coast can see over deep water down
     *  ray {@code r}, summed; a swell arriving down that ray travels the other way. */
    private void chooseSwell(float[] ux,float[] uz,float[] toward,int coast) {
        float px=sea.swellX(),pz=sea.swellZ(),pl=(float)Math.hypot(px,pz);
        if(pl<1e-4F) {px=runX;pz=runZ;} else {px/=pl;pz/=pl;}
        float[] score=new float[RAYS];
        float sx=0,sz=0;
        for(int r=0;r<RAYS;r++) {
            if(coast==0) break;
            float open=toward[r]/coast/FETCH,along=Math.max(0,-(ux[r]*px+uz[r]*pz));
            float s=open*open*(.3F+.7F*along*along);
            score[r]=s;
            sx-=s*s*ux[r];sz-=s*s*uz[r];
        }
        float len=(float)Math.hypot(sx,sz);
        if(len<1e-6F) {sx=px;sz=pz;} else {sx/=len;sz/=len;}
        // Pulled a little toward the planet's own swell even where the coast is open all round, so a coast that sees
        // the whole horizon still takes the swell the weather sent rather than an average of every direction.
        float bx=sx*.8F+px*.2F,bz=sz*.8F+pz*.2F,bl=(float)Math.hypot(bx,bz);
        dirX[SWELL]=bx/bl;dirZ[SWELL]=bz/bl;
        float qx=0,qz=0;
        for(int r=0;r<RAYS;r++) {
            float apart=1+(ux[r]*dirX[SWELL]+uz[r]*dirZ[SWELL]);
            float s=score[r]*SurfWaves.step(.35F,.8F,apart);
            qx-=s*s*ux[r];qz-=s*s*uz[r];
        }
        float ql=(float)Math.hypot(qx,qz);
        float cross=dirX[SWELL]*qz-dirZ[SWELL]*qx;
        // At least sixty degrees from the first, from whichever side has more open water, and never more than a right
        // angle: a second swell is another storm's, and it still comes in off the sea.
        float angle=ql<1e-6F?1.05F:Math.max(1.05F,Math.min(1.57F,(float)Math.acos(Math.max(-1,Math.min(1,
                (qx*dirX[SWELL]+qz*dirZ[SWELL])/ql)))));
        if(ql>=1e-6F&&cross<0) angle=-angle;
        float cs=(float)Math.cos(angle),sn=(float)Math.sin(angle);
        dirX[SWELL2]=dirX[SWELL]*cs-dirZ[SWELL]*sn;dirZ[SWELL2]=dirX[SWELL]*sn+dirZ[SWELL]*cs;
    }

    /** Splits a wind sea of significant height {@code hs} peaking at {@code peak} seconds across the wind bands by the
     *  energy each holds, so the bands together carry exactly that sea. */
    static void windBands(float hs,float peak,float[] into) {
        float total=0;
        for(int t=WIND0;t<TRAINS;t++) {into[t]=SurfWaves.spectrum(PERIOD[t],Math.max(.4F,peak));total+=into[t];}
        for(int t=WIND0;t<TRAINS;t++) into[t]=total>0?hs*(float)Math.sqrt(into[t]/total):0;
    }
    static float mix(float a,float b,float t) {return a+(b-a)*t;}

    /** The offshore wave, bent by the bottom, then broken by it.
     *
     *  REFRACTION is most of what makes a coast look like a coast, and it is not a rotation applied to a crest: it is
     *  what happens when one end of a crest is standing in water that slows it and the other end is not. So it is
     *  solved as that. The phase satisfies |grad phase| = k(depth) -- the eikonal equation -- with the deep water and
     *  the upwind edge of the field held at the plane wave the wind is making, and everything shallower between them
     *  solved by upwind sweeps. Out of that one equation come all of these, none of them written anywhere:
     *
     *  - a crest arriving nearly parallel to the beach however obliquely it came in, because its shoreward end has
     *    been in slow water longer;
     *  - a crest wrapping ROUND a headland instead of crossing it, and closing on it from both sides;
     *  - waves bending into a bay and arriving late and spread thin at the back of it;
     *  - the breaker line following the bathymetry rather than the waterline, so a bar breaks its own line offshore,
     *    the water deepens behind it, and the line re-forms for the beach;
     *  - waves creeping into the lee of an island, which is diffraction, arriving there smaller because the way
     *    round was longer.
     *
     *  FOCUSING falls out of the same field. Where crests converge the ray tube between them narrows and the same
     *  energy stands in less width, so the wave is taller: a headland is loud and the bay behind it is quiet, out of
     *  the divergence of the phase gradient and nothing else. */
    private void waves(float[] deepHeight) {
        int n=size*size;
        boolean[] fixed=new boolean[n];
        // The whole sea's height at a cell, all trains together, before any breaking: a small train riding a big one
        // breaks when the big one does, so each train's breaking is read against this and not only its own height.
        float[] combined=new float[n];
        for(int t=0;t<TRAINS;t++) for(int i=0;i<n;i++) {float h=deepHeight[t*n+i];combined[i]+=h*h;}
        for(int t=0;t<TRAINS;t++) {
            int o=t*n;
            float period=PERIOD[t],deepK=SurfWaves.wavenumber(period,1e4F);
            float dx=dirX[t],dz=dirZ[t];
            double base=(double)deepK*((double)originX*dx+(double)originZ*dz);
            phaseBase[t]=(float)(base-Math.floor(base/(2*Math.PI))*2*Math.PI);
            // Deep is half a deep-water length. Below that the bottom is not felt and there is nothing to refract.
            float deep=.5F*SurfWaves.deepLength(period),deepLength=SurfWaves.deepLength(period);
            for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
                int i=z*size+x;
                wave[o+i]=SurfWaves.wavenumber(period,Math.max(SurfWaves.MIN_DEPTH,depth[i]));
                float plane=deepK*(x*dx+z*dz);
                boolean edge=(x==0&&dx>.05F)||(x==size-1&&dx<-.05F)||(z==0&&dz>.05F)||(z==size-1&&dz<-.05F);
                fixed[i]=(flags[i]&WATER)!=0&&(depth[i]>=deep||shore[i]>REACH+24||edge);
                phase[o+i]=fixed[i]?plane:Float.MAX_VALUE;
            }
            sweep(o,fixed);
            // Water the solve never reached is water no wave can reach either: a pond inside the field with no way
            // out. It keeps the plane wave, which is the best guess available and is never looked at anyway.
            for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
                int i=z*size+x;
                if(phase[o+i]<Float.MAX_VALUE/2) continue;
                if((flags[i]&WATER)!=0) phase[o+i]=deepK*(x*dx+z*dz);
            }
            converge(o);
            for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
                int i=z*size+x;
                if((flags[i]&WATER)==0) continue;
                float d=Math.max(SurfWaves.MIN_DEPTH,depth[i]);
                float shoal=SurfWaves.shoaling(period,d)*focus[o+i];
                float h=Math.min(MAX_HEIGHT,deepHeight[o+i]*shoal);
                float limit=SurfWaves.BREAKER_INDEX*d;
                float all=Math.min(MAX_HEIGHT,(float)Math.sqrt(combined[i])*shoal);
                breaking[o+i]=SurfWaves.step(.42F,1F,Math.max(h,.7F*all)/limit)*SurfWaves.step(.004F,.03F,h);
                height[o+i]=Math.min(h,limit);
                steep[o+i]=height[o+i]/SurfWaves.length(period,d);
                landPhase[o+i]=phase[o+i];
                // How far a sheet of this wave would run up dry ground, bounded two ways. Hunt's run-up makes the
                // horizontal reach the geometric mean of the wave's height and its deep-water length, which on a
                // gentle beach is the whole of it; and no wave throws water much above its own height up a face, so
                // on a steep one the reach is that height over the slope instead. A cliff gets the second, a flat
                // sand beach the first, and nothing anywhere says which kind of shore this is.
                // Hunt's run-up: the horizontal reach of a swash is the geometric mean of the wave's height and its
                // deep-water length. What the SHORE does with that -- a flat beach takes all of it, a cliff face
                // takes the fraction its own steepness allows -- is decided where the sheet is drawn, on the ground
                // it is running up, because that is the only place the steepness of that ground is honest.
                float uncapped=Math.min(3.5F,h);
                runup[o+i]=Math.max(.6F,Math.min(22F,(float)Math.sqrt(uncapped*deepLength)*.95F));
            }
            // The run-up is smoothed on the WATER before it is carried inland. A dry column takes its reach from
            // the one wet cell nearest the sea, so a single cell whose slope read low seeded a finger of swash four
            // blocks up the beach with dry sand either side of it -- a drip running the wrong way down a window.
            for(int round=0;round<2;round++) {
                float[] was=runup.clone();
                for(int z=1;z<size-1;z++) for(int x=1;x<size-1;x++) {
                    int i=z*size+x;
                    if((flags[i]&WATER)==0) continue;
                    runup[o+i]=(was[o+i]*2+was[o+i-1]+was[o+i+1]+was[o+i-size]+was[o+i+size])/6;
                }
            }
            ashore(o,deepK*(dx+dz));
        }
    }

    /** Four sweeps of the Godunov upwind update, twice over. Sweeping rather than marching from a queue: a queue is
     *  exact and costs a heap of fifty thousand entries on a thread the frame is waiting for, and after eight passes
     *  in four directions the difference on a field this size is well under a texel of crest. */
    private void sweep(int o,boolean[] fixed) {
        for(int round=0;round<2;round++) for(int pass=0;pass<4;pass++) {
            boolean backX=(pass&1)!=0,backZ=(pass&2)!=0;
            for(int zi=0;zi<size;zi++) {
                int z=backZ?size-1-zi:zi;
                for(int xi=0;xi<size;xi++) {
                    int x=backX?size-1-xi:xi,i=z*size+x;
                    if(fixed[i]||(flags[i]&WATER)==0) continue;
                    float a=Math.min(x>0?phase[o+i-1]:Float.MAX_VALUE,x<size-1?phase[o+i+1]:Float.MAX_VALUE);
                    float b=Math.min(z>0?phase[o+i-size]:Float.MAX_VALUE,z<size-1?phase[o+i+size]:Float.MAX_VALUE);
                    boolean noA=a>=Float.MAX_VALUE/2,noB=b>=Float.MAX_VALUE/2;
                    if(noA&&noB) continue;
                    float k=wave[o+i],value;
                    if(noA) value=b+k;
                    else if(noB) value=a+k;
                    else if(Math.abs(a-b)>=k) value=Math.min(a,b)+k;
                    else value=(a+b+(float)Math.sqrt(2*k*k-(a-b)*(a-b)))/2;
                    if(value<phase[o+i]) phase[o+i]=value;
                }
            }
        }
    }

    /** Carries the wave up the beach.
     *
     *  Everything the dry side of a coast needs is known at the waterline and only there: how tall the wave was when
     *  it broke, how far past breaking it was, and WHEN. So all of it is carried inland from the water that threw
     *  it, unchanged -- except the advancing phase, which keeps climbing at the shallow-water wavenumber, so the
     *  front of a sheet of swash travels at the speed a sheet of water travels and not at the speed of the swell.
     *
     *  Four directional sweeps rather than a block at a time. Spreading it a block a round is what this used to be,
     *  and it reached two: past that the breaking height on the sand was zero, so the run-up was zero, so a beach
     *  with a twelve-block swash showed one dark block at the waterline and dry sand behind it. */
    private void ashore(int o,float fallback) {
        for(int round=0;round<2;round++) for(int pass=0;pass<4;pass++) {
            boolean backX=(pass&1)!=0,backZ=(pass&2)!=0;
            for(int zi=0;zi<size;zi++) {
                int z=backZ?size-1-zi:zi;
                for(int xi=0;xi<size;xi++) {
                    int x=backX?size-1-xi:xi,i=z*size+x;
                    if((flags[i]&WATER)!=0||shore[i]<-(SurfLook.SWASH+4)) continue;
                    // Eight neighbours, the diagonals costing root two. Four was what this was, and four propagates
                    // along rows and columns: a single wet block could carry its own arrival time twenty blocks
                    // straight inland while the sand beside it kept another, and the beach grew thin vertical
                    // fingers of swash that ran up it like drips down a window.
                    float bestTotal=Float.MAX_VALUE;int from=-1;
                    for(int e=0;e<8;e++) {
                        int nx=x+DX[e],nz=z+DZ[e];
                        if(nx<0||nz<0||nx>=size||nz>=size) continue;
                        int j=nz*size+nx;
                        if(phase[o+j]>=Float.MAX_VALUE/2) continue;
                        float far=e<4?1:1.41421356F,total=phase[o+j]+wave[o+j]*far;
                        if(total<bestTotal) {bestTotal=total;from=j;}
                    }
                    if(from<0||bestTotal>=phase[o+i]) continue;
                    wave[o+i]=wave[o+from];height[o+i]=height[o+from];breaking[o+i]=breaking[o+from];
                    steep[o+i]=steep[o+from];focus[o+i]=focus[o+from];landPhase[o+i]=landPhase[o+from];
                    runup[o+i]=runup[o+from];
                    phase[o+i]=bestTotal;
                }
            }
        }
        for(int z=0;z<size;z++) for(int x=0;x<size;x++) {
            int i=z*size+x;
            if(phase[o+i]>=Float.MAX_VALUE/2) {phase[o+i]=fallback*(x+z);landPhase[o+i]=phase[o+i];}
        }
        // Two rounds of smoothing on the dry side only. What is being smoothed is when the wave arrives and how far
        // it runs, both of which vary slowly along a real beach; the sweep that carried them inland does not, quite.
        for(int round=0;round<4;round++) {
            float[] wasPhase=landPhase.clone(),wasRun=runup.clone();
            for(int z=1;z<size-1;z++) for(int x=1;x<size-1;x++) {
                int i=z*size+x;
                if((flags[i]&WATER)!=0||shore[i]<-(SurfLook.SWASH+2)) continue;
                landPhase[o+i]=(wasPhase[o+i]*2+wasPhase[o+i-1]+wasPhase[o+i+1]+wasPhase[o+i-size]+wasPhase[o+i+size])/6;
                runup[o+i]=(wasRun[o+i]*2+wasRun[o+i-1]+wasRun[o+i+1]+wasRun[o+i-size]+wasRun[o+i+size])/6;
            }
        }
    }
    /** The eight neighbours, the four square ones first. */
    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};

    /** How hard the crests are closing in, and what that does to the height. The divergence of the unit phase
     *  gradient is the rate at which the ray tube between two crests widens, and a wave stands taller by the square
     *  root of how much it narrows. Smoothed first: a numerical divergence of a numerical gradient is all corners. */
    private void converge(int o) {
        int n=size*size;
        float[] raw=new float[n],ux=new float[n],uz=new float[n];
        for(int z=1;z<size-1;z++) for(int x=1;x<size-1;x++) {
            int i=z*size+x;
            float gx=phase[o+i+1]-phase[o+i-1],gz=phase[o+i+size]-phase[o+i-size];
            float len=(float)Math.sqrt(gx*gx+gz*gz);
            if(len<1e-6F) continue;
            ux[i]=gx/len;uz[i]=gz/len;
        }
        for(int z=1;z<size-1;z++) for(int x=1;x<size-1;x++) {
            int i=z*size+x;
            raw[i]=(ux[i+1]-ux[i-1]+uz[i+size]-uz[i-size])/2;
        }
        for(int round=0;round<3;round++) {
            float[] was=raw.clone();
            for(int z=1;z<size-1;z++) for(int x=1;x<size-1;x++) {
                int i=z*size+x;
                raw[i]=(was[i]*2+was[i-1]+was[i+1]+was[i-size]+was[i+size])/6;
            }
        }
        // Over about ten blocks of run. Clamped hard: a divergence read off a lattice can be anything at a cusp, and
        // a wave five times its own height at a rock is not a coast, it is an arithmetic fault with a view.
        for(int i=0;i<n;i++) focus[o+i]=(float)Math.max(.55,Math.min(1.7,Math.exp(-5*raw[i])));
    }
    /** The whole sea's height at a cell, all trains together (the root of the sum of their squares), after shoaling
     *  and breaking. What a lagoon is glassy in and an exposed coast is loud in. */
    public float seaHeight(int i) {
        int n=cells();
        float s=0;
        for(int t=0;t<TRAINS;t++) {float h=height[t*n+i];s+=h*h;}
        return (float)Math.sqrt(s);
    }

    /** Radians per second of a train. */
    public static float omega(int train) {return 2*(float)Math.PI/PERIOD[train];}

    /** Reads a per-cell float with bilinear interpolation, so nothing the drawing pass makes is stepped at the block
     *  lattice. {@code x,z} are cell coordinates: a whole number is the CENTRE of that block's column, so a vertex at
     *  the corner of block (x,z) reads at (x-0.5,z-0.5). Outside the field it returns {@code outside}. */
    public float sample(float[] a,float x,float z,float outside) {return sample(a,0,x,z,outside);}
    /** The same, into one train's slice of a per-train array. */
    public float sample(float[] a,int train,float x,float z,float outside) {
        float fx=x-originX,fz=z-originZ;
        if(fx<0||fz<0||fx>size-1||fz>size-1) return outside;
        int x0=(int)fx,z0=(int)fz,x1=Math.min(size-1,x0+1),z1=Math.min(size-1,z0+1),o=train*size*size;
        float tx=fx-x0,tz=fz-z0;
        return mix(mix(a[o+z0*size+x0],a[o+z0*size+x1],tx),mix(a[o+z1*size+x0],a[o+z1*size+x1],tx),tz);
    }
}
