package org.realisticworldgen.planet;

import java.util.concurrent.atomic.AtomicReferenceArray;
import org.realisticworldgen.planet.riverform.OwnerScan;

/**
 * Static downstream-current authority for the source-water columns authored by the surface-river model.
 *
 * <p>This is a reach-scale volume simulation, not a per-block fluid solver, and
 * {@link Current#speedBlocksPerTick()} is not metres per second. The terrain
 * model's discharge is a precipitation-weighted routing proxy without physical volume units. The live volume ledger
 * converts one unit of that proxy to {@link #DISCHARGE_UNIT} block volumes per tick. Dividing by the wetted section
 * gives the water velocity; a gameplay ceiling limits the motion applied to entities.</p>
 *
 * <p>CUBE is deliberately unsupported until a face-local direction is transported into world coordinates. Waterfalls
 * and falling sheets are excluded because their vertical motion needs a separate authority.</p>
 */
public final class RiverCurrents {
    public static final double MAX_SPEED_BLOCKS_PER_TICK=.085;
    public static final double DISCHARGE_UNIT=.008;
    private static final int CACHE_SLOTS=256;

    public record Current(int reach,double parameter,double directionX,double directionZ,
                          double relativeIntensity,double speedBlocksPerTick,int minY,int maxY) {
        public static final Current NONE=new Current(-1,Double.NaN,0,0,0,0,1,0);
        public boolean present() {return reach>=0;}
        public boolean containsY(int y) {return present()&&y>=minY&&y<=maxY;}
    }
    /**
     * The new flow of one source-water column (design 3.1.2): one record for the direction, the signed lateral
     * position, the rapid class and the static base speed {@code u_col} (speed law with the depth profile).
     * It lives beside {@link Current}, whose path is untouched.
     *
     * <p><b>Thread safety:</b> immutable record.</p>
     *
     * @param channelKey geometry key of the channel; today the reach cell index (RIVER-REALISM may give threads their own)
     * @param scaleKey   discharge scale key; today the reach cell index, shared by every channel of one reach later
     * @param t          the AXIS parameter: the Bezier parameter of {@code rivers.point}, which is what
     *                   {@code rapidIntensity(reach, t)} takes. It is NEVER a frame t: {@code RiverCurrents.flow} is not
     *                   the inverse of {@link RiverFrame} (whose t is an arc-length fraction); to get a frame t for a
     *                   column call {@link RiverFrame#project}
     * @param dirX       downstream unit direction, x
     * @param dirZ       downstream unit direction, z
     * @param lateral    signed across-channel position n as a fraction of the half-width, +n toward the normal
     *                   {@code (-dirZ, +dirX)}; |n| is below 1 inside the channel
     * @param rapid      rapid intensity in [0,1]
     * @param rapidClass {@link RiverFlowLaw#RAPID_NONE} or the {@code RiverNetwork.RapidClass} ordinal
     * @param baseSpeed  {@code u_col} in blocks per tick at scale 1, at most {@link RiverFlowLaw#ABS_CAP}
     * @param minY       lowest water Y of the column
     * @param maxY       highest water Y of the column
     */
    public record Flow(long channelKey,long scaleKey,double t,double dirX,double dirZ,double lateral,double rapid,
                       int rapidClass,double baseSpeed,int minY,int maxY) {
        public static final Flow NONE=new Flow(-1,-1,Double.NaN,0,0,0,0,RiverFlowLaw.RAPID_NONE,0,1,0);
        public boolean present() {return channelKey>=0;}
        public boolean containsY(int y) {return present()&&y>=minY&&y<=maxY;}
    }
    /**
     * The governing reach of a column. {@code rapid} is the window's hard intensity (what the generator and the channel depth
     * read); {@code flowRapid} is the same window with its ends made irregular for the flow ({@link #flowRapid}). {@code other}
     * is the next-nearest reach when it is nearly as close, with its share {@code otherWeight} (at most one half): the speed
     * is blended between the two so it has no step where ownership switches.
     */
    private record Owner(int reach,double t,double width,double rapid,double lateral,double flowRapid,Owner other,double otherWeight) {}
    private record Cand(int from,long projection,double ratio,double width,double t,double lateral) {}
    private record Entry(long key,Chunk value) {}
    private record Chunk(int minX,int minZ,Current[] columns) {}
    private record FlowEntry(long key,Flow[] columns) {}

    private final PlanetModel model;
    private final AtomicReferenceArray<Entry> chunks=new AtomicReferenceArray<>(CACHE_SLOTS);
    private final AtomicReferenceArray<FlowEntry> flowChunks=new AtomicReferenceArray<>(CACHE_SLOTS);

    /** Plain water slope per reach slot, NaN until first asked (a benign race: every thread computes the same value). */
    private final float[] plainSlopes;

    private RiverCurrents(PlanetModel model) {
        this.model=model;
        plainSlopes=new float[model.rivers.reachCount()];
        java.util.Arrays.fill(plainSlopes,Float.NaN);
    }

    /** Smallest water drop, blocks, the plain-slope window must hold before it stops growing (water lies on whole blocks). */
    static final int SLOPE_WINDOW_DROP=2;
    /** Shortest and longest traced length of the plain-slope window, blocks. */
    static final double SLOPE_WINDOW_MIN=64,SLOPE_WINDOW_MAX=2048;

    /**
     * The plain water slope at parameter {@code t} of a reach, joined to its neighbours so the speed has no step where two
     * reaches meet: the middle of the reach reads its own {@link #plainSlope(int)}, each end the mean of it and the
     * neighbour's (the reach below at t = 1, the largest reach feeding it at t = 0), with a smoothstep between. No
     * neighbour (a lake, a waterfall, a head or the end of the network) means no join at that end.
     */
    public double plainSlope(int from,double t) {
        double own=plainSlope(from);
        t=Math.max(0,Math.min(1,t));
        int other=t>=.5?downstreamJoin(from):upstreamJoin(from);
        if(other<0)return own;
        double edge=(plainSlope(other)+own)*.5,w=Noise.smooth(Math.abs(t-.5)*2);
        return own+(edge-own)*w;
    }

    private int downstreamJoin(int from) {
        int to=model.drainage.downstream(from);
        if(to<0||!model.rivers.contains(to)||model.rivers.waterfall(to)!=null||model.lakes.lake(to)>=0)return -1;
        return to;
    }

    private int upstreamJoin(int from) {
        if(model.lakes.lake(from)>=0)return -1;
        int best=-1;double most=-1;
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0)continue;
            int n=model.grid.neighbor(from,dx,dz);
            if(n<0||n==from||!model.rivers.contains(n)||model.drainage.downstream(n)!=from||model.rivers.waterfall(n)!=null)continue;
            double acc=model.drainage.accumulation(n);
            if(acc>most){most=acc;best=n;}
        }
        return best;
    }

    /**
     * The plain water slope of a reach (fix/river-speeds): the water drop over the traced (sinuous) channel length of the
     * reach and the reaches below it, rapids taken out (their drop and their window), the window growing downstream until
     * it holds {@link #SLOPE_WINDOW_DROP} blocks of drop and {@link #SLOPE_WINDOW_MIN} blocks of length, or
     * {@link #SLOPE_WINDOW_MAX} blocks of length. It stops before a waterfall, after a reach that ends in a lake, and at the
     * end of the network, so water held at a lake's or the sea's level reads 0 (still). Runtime only: no generation code
     * reads it. 0 for a cell that holds no reach.
     */
    public double plainSlope(int from) {
        int slot=model.rivers.reachSlot(from);
        if(slot<0)return 0;
        float cached=plainSlopes[slot];
        if(!Float.isNaN(cached))return cached;
        double drop=0,length=0;int at=from;
        for(int k=0;k<64&&at>=0&&model.rivers.contains(at)&&model.rivers.waterfall(at)==null;k++) {
            double sin=Math.max(1,model.rivers.sinuosity(at)),reach=model.rivers.reachLength(at)*sin;
            double fall=model.rivers.grade(at,0)-model.rivers.grade(at,1);
            var rapid=model.rivers.rapid(at);
            if(rapid!=null){fall-=Math.max(0,rapid.top()-rapid.bottom());reach-=(rapid.endParameter()-rapid.startParameter())*reach;}
            drop+=Math.max(0,fall);length+=Math.max(0,reach);
            if((drop>=SLOPE_WINDOW_DROP&&length>=SLOPE_WINDOW_MIN)||length>=SLOPE_WINDOW_MAX)break;
            int to=model.drainage.downstream(at);
            if(to<0||!model.rivers.contains(to)||model.lakes.lake(to)>=0)break;
            at=to;
        }
        double slope=length>1?drop/length:0;
        plainSlopes[slot]=(float)slope;
        return (float)slope;
    }

    public static RiverCurrents of(PlanetModel model) {
        RiverCurrents cached=model.derived(RiverCurrents.class);
        return cached!=null?cached:model.derive(RiverCurrents.class,new RiverCurrents(model));
    }

    /** The current governing this water voxel, or {@link Current#NONE}. */
    public Current at(int x,int y,int z) {
        Current current=column(x,z);
        return current.containsY(y)?current:Current.NONE;
    }

    /** The current and exact authored-water Y range in a surface column, independent of the queried Y. */
    public Current column(int x,int z) {
        if(model.config.topology()==PlanetConfig.Topology.CUBE)return Current.NONE;
        x=model.grid.wrapBlock(x);z=model.grid.wrapBlock(z);
        int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
        long key=((long)minX<<32)^(minZ&0xffffffffL);
        int slot=(int)Noise.mix(key)&(CACHE_SLOTS-1);
        Entry entry=chunks.get(slot);
        if(entry==null||entry.key!=key) {
            entry=new Entry(key,build(minX,minZ,key,flowChunks.get(slot)));
            chunks.set(slot,entry);
        }
        return entry.value.columns[(z-minZ)*16+x-minX];
    }

    /**
     * The new flow of this water column (speed law 3.1.2, direction, signed lateral, rapid class), or
     * {@link Flow#NONE}. Same eligibility as {@link #column}: no CUBE topology, falls, lakes or standing water above.
     */
    public Flow flow(int x,int z) {
        if(model.config.topology()==PlanetConfig.Topology.CUBE)return Flow.NONE;
        x=model.grid.wrapBlock(x);z=model.grid.wrapBlock(z);
        int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
        long key=((long)minX<<32)^(minZ&0xffffffffL);
        int slot=(int)Noise.mix(key)&(CACHE_SLOTS-1);
        FlowEntry entry=flowChunks.get(slot);
        if(entry==null||entry.key!=key) {
            Flow[] values=new Flow[256];
            if(!possibleRiver(minX,minZ))java.util.Arrays.fill(values,Flow.NONE);
            else {
                // Both readers have identical eligibility. A fully published same-chunk miss is
                // definitive, but wet columns still need the independent speed and blending laws.
                Entry peer=chunks.get(slot);
                Current[] known=peer!=null&&peer.key==key?peer.value.columns:null;
                for(int i=0;i<256;i++)
                    values[i]=known!=null&&!known[i].present()?Flow.NONE:resolveFlow(minX+(i&15),minZ+(i>>4));
            }
            entry=new FlowEntry(key,values);
            flowChunks.set(slot,entry);
        }
        return entry.columns[(z-minZ)*16+x-minX];
    }

    /**
     * The cheap quick reject of the chunk (chunk coordinates): false when no river reach can touch it (and always false
     * for CUBE topology), so the caller never samples its 256 columns. True only means "might"; {@link #flow} decides.
     */
    public boolean mayHaveRiver(int chunkX,int chunkZ) {
        return model.config.topology()!=PlanetConfig.Topology.CUBE&&possibleRiver(chunkX*16,chunkZ*16);
    }

    /** The flow if the water voxel at y belongs to a river column, else {@link Flow#NONE}. */
    public Flow flowAt(int x,int y,int z) {
        Flow flow=flow(x,z);
        return flow.containsY(y)?flow:Flow.NONE;
    }

    /** Exact pre-exclusion argmin, exposed to same-package authority regressions. */
    int governingReach(int x,int z) {Owner owner=owner(x,z);return owner==null?-1:owner.reach;}
    double governingEnvelope(int x,int z) {Owner owner=owner(x,z);return owner==null?Double.NaN:owner.width;}

    private Chunk build(int minX,int minZ,long key,FlowEntry peer) {
        Current[] values=new Current[256];
        // Ocean animals also ask the fluid hook for a current. A whole chunk with no possible river must not
        // sample 256 expensive terrain columns merely to return NONE. The radius covers every cell a block in
        // this chunk can map to, plus the governing-reach scan's maximum three-cell halo.
        if(!possibleRiver(minX,minZ)){java.util.Arrays.fill(values,Current.NONE);return new Chunk(minX,minZ,values);}
        // Keep the snapshot local. Eviction or concurrent publication in the other table is harmless.
        Flow[] known=peer!=null&&peer.key==key?peer.columns:null;
        for(int i=0;i<256;i++)
            values[i]=known!=null&&!known[i].present()?Current.NONE:resolve(minX+(i&15),minZ+(i>>4));
        return new Chunk(minX,minZ,values);
    }

    private boolean possibleRiver(int minX,int minZ) {
        int centre=model.grid.cellAt(minX+7.5,minZ+7.5);
        int radius=(int)Math.ceil(8/model.config.cellWidth())+4;
        for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++)
            if(wetRiver(model.grid.neighbor(centre,dx,dz)))return true;
        return false;
    }

    /** Whether the cell holds a traced surface-water reach. */
    private boolean wetRiver(int cell) {
        return model.rivers.contains(cell);
    }

    /** The sample of a column that holds plain river water (no fall, lake or standing body above), else null.
     *  Both current readers first check the reach and waterfall. Sampling even one unowned column here
     *  can otherwise build an erosion tile just to return NONE. */
    private PlanetModel.Sample riverColumn(int x,int z) {
        PlanetModel.Sample sample=model.column(x,z);
        if(sample.channelDistance()>=1||!Double.isFinite(sample.riverWater())||Double.isFinite(sample.fallingWater()))
            return null;
        // A lake may share even the same plane as its outlet river. It remains standing-water authority here.
        var face=model.grid.facePoint(x,z);
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        if(Double.isFinite(model.lakes.water(model.grid,face.face(),gx,gz,sample.height())))return null;
        // Ocean or another standing body above the channel likewise wins this plan-view column.
        if(Double.isFinite(sample.water())&&sample.water()>sample.riverWater()+1e-6)return null;
        return sample;
    }

    private Flow resolveFlow(int x,int z) {
        Owner owner=owner(x,z);
        if(owner==null||model.rivers.waterfall(owner.reach)!=null)return Flow.NONE;
        PlanetModel.Sample sample=riverColumn(x,z);
        if(sample==null)return Flow.NONE;
        int minY=sample.top(model.config.seaLevel())+1,maxY=(int)Math.floor(sample.riverWater());
        if(maxY<minY)return Flow.NONE;
        double[] direction=direction(owner.reach,owner.t);
        if(direction==null)return Flow.NONE;
        double columnDepth=sample.riverWater()-sample.height();
        var rapid=model.rivers.rapid(owner.reach);
        int rapidClass=rapid!=null&&owner.flowRapid>0?rapid.kind().ordinal():RiverFlowLaw.RAPID_NONE;
        double base;
        if(owner.other==null)base=columnSpeed(owner,columnDepth,Double.NaN);
        else {
            // Two reaches nearly equally close. The bed steps where ownership switches (each reach carves its own section), so
            // near the switch the depth profile reads the typical cross-section at this across-channel position instead of the
            // bed, and the speed is blended between the two reaches (half and half at the switch itself), never above the
            // owner's own cap: no straight line is drawn across the channel where ownership changes.
            double reachDepth=model.riverChannelDepth(owner.reach,owner.t,owner.width,owner.rapid);
            double near=2*owner.otherWeight;   // 1 at the switch, 0 at the edge of the band
            double p=Noise.lerp(RiverFlowLaw.profile(columnDepth,reachDepth),sectionProfile(owner.lateral),near);
            base=columnSpeed(owner,columnDepth,p);
            double other=columnSpeed(owner.other,columnDepth,p);
            double ramp=rapidClass==RiverFlowLaw.RAPID_NONE||!(rapid.intensity()>0)?0:Math.max(0,Math.min(1,owner.flowRapid/rapid.intensity()));
            base=Math.min(Math.min(RiverFlowLaw.ABS_CAP,RiverFlowLaw.cap(ramp,rapidClass)),base+(other-base)*owner.otherWeight);
        }
        return new Flow(owner.reach,owner.reach,owner.t,direction[0],direction[1],owner.lateral,owner.flowRapid,
                rapidClass,base,minY,maxY);
    }

    /** The depth profile of a typical cross-section at lateral position n (the census median of d/d_reach is 1 mid-channel, 0.88 at n = .5, 0.25 at .8). */
    static double sectionProfile(double lateral) {
        double n=Math.min(1,Math.abs(lateral))/.86,h=Math.max(.1,1-n*n*n*n);
        return RiverFlowLaw.profile(h,1);
    }

    /**
     * The static base speed of a column as read from one reach (the speed law on this reach's own width, depth, slope, rapid).
     * @param profile the depth profile to use, or NaN for this column's own (its bed depth over this reach's depth)
     */
    private double columnSpeed(Owner owner,double columnDepth,double profile) {
        // each reach reads its own texture, in its own along and across coordinates (nothing far from the origin), and the blend of the
        // two reaches near an ownership switch blends the textures too
        double texture=speedTexture(model.seed^((long)owner.reach*0x9e3779b97f4a7c15L),owner.t*model.rivers.reachLength(owner.reach),owner.lateral*owner.width);
        double reachDepth=model.riverChannelDepth(owner.reach,owner.t,owner.width,owner.rapid);
        double u0=RiverFlowLaw.continuitySpeed(model.drainage.accumulation(owner.reach),owner.width,reachDepth);
        var rapid=model.rivers.rapid(owner.reach);
        int rapidClass=rapid!=null&&owner.flowRapid>0?rapid.kind().ordinal():RiverFlowLaw.RAPID_NONE;
        // the window's own 0..1 entry and exit ramp; the speed comes from the rapid's slope and this column's water depth
        double ramp=rapidClass==RiverFlowLaw.RAPID_NONE||!(rapid.intensity()>0)?0:Math.max(0,Math.min(1,owner.flowRapid/rapid.intensity()));
        // outside a rapid the speed comes from the reach's plain water slope and depth; the chute term fades in over the ramp
        return RiverFlowLaw.baseSpeed(u0,plainSlope(owner.reach,owner.t),reachDepth,ramp,rapidClass,
                (Double.isNaN(profile)?RiverFlowLaw.profile(columnDepth,reachDepth):profile)*texture,rapidClass==RiverFlowLaw.RAPID_NONE?0:rapid.slope(),columnDepth);
    }

    /** Strength of the speed texture (share of the speed) and its along and across noise cells, blocks. */
    static final double TEXTURE=0.09,TEXTURE_ALONG=15,TEXTURE_ACROSS=6;

    /**
     * A multiplier near 1 on the river speed of a column: streaks of faster and slower water that follow the flow (noise
     * stretched along the channel, in the column's along and across coordinates). A reach's speed is smooth and nearly the same right across a channel, so a speed class edge would otherwise be
     * a straight line across it; this wobbles every class edge. Deterministic, continuous in the position, mean 1 over
     * the section.
     *
     * @param along   position along the flow direction, blocks
     * @param across  position across it, blocks
     */
    static double speedTexture(long seed,double along,double across) {
        long s=Noise.mix(seed^0x5eedc0ffeeL);
        double streak=(Noise.value(s,along/TEXTURE_ALONG,0,across/TEXTURE_ACROSS)+.25*Noise.value(s+1,along/(TEXTURE_ALONG*.4),0,across/(TEXTURE_ACROSS*.5)))/1.25;
        return 1+TEXTURE*streak*2;
    }

    /** Width of the band, in blocks of distance difference, over which a second reach blends in; half the weight at equal distance. */
    static final double BLEND_BAND=12;
    /** Second reaches farther than this ratio are never blended (they are not part of this channel). */
    static final double BLEND_MAX_RATIO=1.6;
    /** Ramp share of a window's length per end, and the extension of each end that keeps the fast area what it was. */
    static final double RAMP_SHARE=0.28,RAMP_EXTEND=0.02;
    /** Tongue reach (thalweg ahead of the banks) and ragged noise, shares of the irregularity unit; noise cell, blocks. */
    static final double TONGUE=1.0,RAGGED=0.6,RAGGED_CELL=3.5;

    /**
     * The rapid window's intensity for the FLOW of a column: the window of {@link RiverNetwork#rapidIntensity} with its two
     * ends irregular instead of straight across. Each end sits further out in the thalweg than at the banks (a riffle head is a
     * tongue of fast water, not a wall), moved again by a deterministic noise of the across-channel position, and the ramp is
     * longer and uneven. The mean window length is the hard window's, so class shares hold. Runtime only: the generator and
     * the channel depth read the hard window ({@code Owner.rapid}).
     *
     * @param t       hard AXIS parameter of the column in its reach
     * @param lateral across-channel position as a fraction of the half-width, signed
     * @param width   half-width of the channel here, blocks
     */
    double flowRapid(int from,double t,double lateral,double width) {
        var r=model.rivers.rapid(from);
        if(r==null)return 0;
        double length=r.reachLength(),span=(r.endParameter()-r.startParameter())*length;
        if(!(span>1e-6))return 0;
        double n2=Math.min(1,lateral*lateral),lat=lateral*Math.max(1,width)/RAGGED_CELL;
        // the size of the irregularity follows the channel as well as the window: a riffle head is as long as the channel is wide
        double unit=Math.min(0.4*span,Math.max(0.18*span,0.6*width));
        long seed=Noise.mix(model.seed^((long)from*0x9e3779b97f4a7c15L));
        double lean=unit*TONGUE*(0.4-1.3*n2);   // mean about 0 over the section: the thalweg runs ahead of the banks, the window length holds
        double up=(t-r.startParameter())*length+span*RAMP_EXTEND+lean+unit*RAGGED*Noise.value(seed,lat,0,0.5);
        double down=(r.endParameter()-t)*length+span*RAMP_EXTEND+lean+unit*RAGGED*Noise.value(seed+1,lat,0,0.5);
        double edge=Math.min(up,down);
        if(edge<=0)return 0;
        double ramp=Math.min(0.45*span,Math.max(span*RAMP_SHARE,1.1*unit))*(1+0.35*Noise.value(seed+2,lat*.6,0,0.5));
        return r.intensity()*Noise.smooth(Noise.clamp(edge/ramp,0,1));
    }

    private Current resolve(int x,int z) {
        Owner owner=owner(x,z);
        if(owner==null||model.rivers.waterfall(owner.reach)!=null)return Current.NONE;
        PlanetModel.Sample sample=riverColumn(x,z);
        if(sample==null)return Current.NONE;
        // The generator rebuilds core channels to Sample.top(sea)==floor(height), unlike ordinary terrain's h+.5 top.
        int minY=sample.top(model.config.seaLevel())+1,maxY=(int)Math.floor(sample.riverWater());
        if(maxY<minY)return Current.NONE;
        double[] direction=direction(owner.reach,owner.t);
        if(direction==null)return Current.NONE;
        double depth=model.riverChannelDepth(owner.reach,owner.t,owner.width,owner.rapid);
        double area=Math.max(1e-6,2*owner.width*depth);
        double intensity=Math.max(0,model.drainage.accumulation(owner.reach)/area);
        double speed=speedForIntensity(intensity);
        return new Current(owner.reach,owner.t,direction[0],direction[1],intensity,speed,minY,maxY);
    }

    /** The routed block-volume rate divided by the modelled wetted section, with a movement safety ceiling. */
    public static double speedForIntensity(double intensity) {
        if(Double.isNaN(intensity)||intensity<=0)return 0;
        if(intensity==Double.POSITIVE_INFINITY)return MAX_SPEED_BLOCKS_PER_TICK;
        return Math.min(MAX_SPEED_BLOCKS_PER_TICK,DISCHARGE_UNIT*intensity);
    }

    /** Same candidate order as the terrain scan, retaining the runner-up for speed blending. */
    private Owner owner(int x,int z) {
        var face=model.grid.facePoint(x,z);
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        int cx=(int)Math.round(gx),cz=(int)Math.round(gz);
        var candidates=model.channels.legacyCandidates(face.face(),cx,cz);
        Cand best=null,second=null;
        for(int k=candidates.from();k<candidates.to();k++) {
            int from=candidates.cells()[k];
            long projection=model.rivers.project(from,gx,gz);
            double t=model.rivers.fallParameter(from,projection);
            double distance=Math.sqrt(RiverNetwork.distanceSquared(projection))*model.config.cellWidth();
            double width=model.rivers.channelWidth(from,t,distance);
            double section=model.rivers.sectionRatio(from,gx,gz);
            boolean migrated=Double.isFinite(section)&&section>=0;
            // sampledEnvelope can lazily build the whole planet's braid plan. The mouth
            // only narrows it, and no reach outside the blend band can affect either speed.
            // Migrated sections use their own membership test, not projected distance.
            if(!migrated) {
                double limit=Math.max(width,Math.max(model.rivers.effectiveWidth(from,width),model.rivers.braidCap(from)));
                if(distance>BLEND_MAX_RATIO*limit)continue;
            }
            double effective=model.rivers.sampledEnvelope(from,t,width);
            double mouthTip=model.rivers.mouthTip(from,projection,gx,gz,effective);
            effective*=mouthTip;
            double ratio=migrated?section/mouthTip:distance/effective;
            // In a shared pool the tributary yields the bed to the receiving river.
            // It must not set the flow key or contribute a second speed there.
            if(ratio<1&&OwnerScan.yieldToTrunk(model.channels,from,gx,gz,model.config.cellWidth())>0)continue;
            if(migrated&&distance>0&&ratio>0&&Double.isFinite(ratio))effective=distance/ratio;
            if(best==null||ratio<best.ratio) {
                second=best;
                best=new Cand(from,projection,ratio,effective,t,RiverNetwork.side(projection)*ratio);
            } else if(second==null||ratio<second.ratio)
                second=new Cand(from,projection,ratio,effective,t,RiverNetwork.side(projection)*ratio);
        }
        if(best==null||best.ratio>=1)return null;
        Owner other=null;double weight=0;
        double gap=second==null?0:(second.ratio-best.ratio)*Math.min(second.width,best.width);   // about how many blocks farther the second reach is (the narrower channel sets the pace); 0 where ownership switches
        if(second!=null&&second.ratio<BLEND_MAX_RATIO&&gap<BLEND_BAND&&model.rivers.waterfall(second.from)==null) {
            other=finish(second,gx,gz,null,0);
            weight=.5*(1-Noise.smooth(Noise.clamp(gap/BLEND_BAND,0,1)));
        }
        return finish(best,gx,gz,other,weight);
    }

    private Owner finish(Cand c,double gx,double gz,Owner other,double weight) {
        // PlanetModel measures rapid membership at the hard fall parameter, before softening the section parameter.
        double rapid=model.rivers.rapidIntensity(c.from,c.t),t=c.t;
        double flowRapid=model.rivers.rapid(c.from)!=null?flowRapid(c.from,c.t,c.lateral,c.width):0;
        if(model.rivers.waterfall(c.from)==null)t=model.rivers.softParameter(c.from,c.projection,gx,gz);
        return new Owner(c.from,t,c.width,rapid,c.lateral,flowRapid,other,weight);
    }

    /** The unit vector in X and Z the reach runs downstream at parameter {@code t}, or null (the flood over a dry bed runs this way). */
    double[] downstream(int reach,double t) {return direction(reach,t);}

    private double[] direction(int reach,double t) {
        double dt=1.0/(RiverNetwork.STEPS*8),a=Math.max(0,t-dt),b=Math.min(1,t+dt);
        if(b-a<1e-9)return null;
        var p=model.rivers.point(reach,a);var q=model.rivers.point(reach,b);
        double dx=q.x()-p.x(),dz=q.z()-p.z();
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
            double n=model.grid.n;
            dx-=n*Math.rint(dx/n);dz-=n*Math.rint(dz/n);
        }
        double length=Math.hypot(dx,dz);
        return length>1e-9&&Double.isFinite(length)?new double[]{dx/length,dz/length}:null;
    }

}
