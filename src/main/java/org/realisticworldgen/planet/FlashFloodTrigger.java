package org.realisticworldgen.planet;

import java.util.List;

/** When rain over a catchment starts and stops a flash flood: the pure trigger (PHASE3 P3-9, design 5.3).
 *
 *  The input is what the precipitation ledger's watched ring keeps for the catchment cells of one canyon: per ring step
 *  (normally 100 ticks) the liquid precipitation the cell was delivered, in millimetres over the step. This class turns
 *  those into one storm per catchment, with no game object, no clock of its own and no state:
 *  <ul>
 *  <li>the catchment's rate is the area-weighted mean liquid over its cells, per tick ({@link #meanLiquid});</li>
 *  <li>a storm BEGAN at the start of the first step whose rate is at or above {@link #BEGIN_RATE} (0.002 mm a tick, about
 *      a 0.11 rain intensity, a calibration number);</li>
 *  <li>it STOPPED at the start of the first run of {@link #END_TICKS} ticks (600) whose steps are all below
 *      {@link #END_FRACTION} of that rate; until that run is complete it is still raining, so a gap between two bursts
 *      shorter than 30 s does not end the flood;</li>
 *  <li>after it stopped, a later step at or above the begin rate starts a NEW storm: the answer is always the newest;</li>
 *  <li>age and time since stopping are capped at the ring's {@link #RING_TICKS} (6,400): the ring cannot tell a longer
 *      storm from this one, and {@code SlotCanyons.flood} has long reached its peak by then;</li>
 *  <li>with no ring coverage over the catchment (the cells were not watched yet, or the ring is shorter than the storm)
 *      the slice's uniform rate stands in and the storm is flagged {@code timed = false}.</li>
 *  </ul>
 *  A player who walks into a canyon mid-storm gets the same answer as one who was there all along: the storm is derived
 *  from the ring each pass and is not remembered per player, so its age is {@code now - began}. */
public final class FlashFloodTrigger {
    private FlashFloodTrigger() {}

    /** Delivered liquid, millimetres a tick, at which a storm begins (CAL). */
    public static final double BEGIN_RATE=.002;
    /** A step below this fraction of {@link #BEGIN_RATE} counts toward the end of the storm. */
    public static final double END_FRACTION=.4;
    /** Ticks the rate must stay below {@code END_FRACTION * BEGIN_RATE} for the storm to be over. */
    public static final int END_TICKS=600;
    /** The ring's length: no age or time since stopping reads longer than this. */
    public static final int RING_TICKS=6400;
    /** How many model cells a catchment spans on a side: 3 model cells either side of the head's cell. */
    /** Rounding slack on the two comparisons: a rate that went through a step's mm and back is the threshold, not under it. */
    private static final double EPS=1e-12;
    public static final int CATCHMENT_RADIUS=3;
    public static final int CATCHMENT_CELLS=(2*CATCHMENT_RADIUS+1)*(2*CATCHMENT_RADIUS+1);

    /** One ring step over a catchment: its tick span and the catchment's area-weighted mean liquid over the step, mm. */
    public record Step(long startTick,long endTick,double meanLiquidMm) {
        /** Total: a reversed step reads as an empty one (rate 0), never a throw in a tick path. */
        public Step {
            endTick=Math.max(endTick,startTick);
        }
        /** Millimetres a tick; zero for an empty or non-finite step. */
        public double rate() {
            long span=endTick-startTick;
            return span<=0||!Double.isFinite(meanLiquidMm)||meanLiquidMm<0?0:meanLiquidMm/span;
        }
    }

    /** The catchment's storm at one tick. {@code none()} is clear air with nothing in the ring to say otherwise. */
    public record Storm(boolean exists,boolean raining,long began,long stopped,long now,boolean timed) {
        public static Storm none(long now,boolean timed) {return new Storm(false,false,Long.MIN_VALUE,Long.MIN_VALUE,now,timed);}
        /** Ticks since the storm began, capped at the ring; 0 when there is no storm. */
        public int age() {return exists?(int)Math.clamp(now-began,0,RING_TICKS):0;}
        /** Ticks since it stopped, capped at the ring; 0 while it is still raining or when there is no storm. */
        public int since() {return exists&&!raining?(int)Math.clamp(now-stopped,0,RING_TICKS):0;}
    }

    /** The area-weighted mean of a catchment's per-cell liquid. {@code weights} may be null (equal areas, a plane
     *  topology's model cells); a non-finite or negative value counts as dry and a zero total weight gives zero. */
    public static double meanLiquid(double[] liquid,double[] weights) {
        if(liquid==null||liquid.length==0) return 0;
        double sum=0,total=0;
        for(int i=0;i<liquid.length;i++) {
            double w=weights==null?1:i<weights.length?weights[i]:0;
            if(!(w>0)||!Double.isFinite(w)) continue;
            double v=liquid[i];
            total+=w;
            if(Double.isFinite(v)&&v>0) sum+=v*w;
        }
        return total>0?sum/total:0;
    }

    /** The storm over a catchment at {@code now}, from its ring steps, oldest first. Steps that start at or after
     *  {@code now} are ignored (the worker deposits up to 200 ticks ahead of the clock hydrology reads); a step that
     *  straddles {@code now} counts for the part before it. {@code steps} that are null or leave nothing before
     *  {@code now} are NOT a clear sky: they are no information, and the caller's slice-uniform answer
     *  ({@link #uniform}) applies. */
    public static Storm evaluate(List<Step> steps,long now) {
        if(steps==null||steps.isEmpty()) return null;
        boolean any=false,raining=false,exists=false;
        long began=0,stopped=0,lowFrom=0,lowTicks=0;
        for(Step step:steps) {
            if(step.startTick()>=now) break;
            long span=Math.min(step.endTick(),now)-step.startTick();
            if(span<=0) continue;
            any=true;
            double rate=step.rate();
            if(rate>=BEGIN_RATE-EPS) {
                if(!raining) {
                    began=step.startTick();exists=true;raining=true;
                }
                lowTicks=0;
            } else if(raining) {
                if(rate<END_FRACTION*BEGIN_RATE-EPS) {
                    if(lowTicks==0) lowFrom=step.startTick();
                    lowTicks+=span;
                    if(lowTicks>=END_TICKS) {raining=false;stopped=lowFrom;lowTicks=0;}
                } else lowTicks=0;
            }
        }
        if(!any) return null;
        if(!exists) return Storm.none(now,true);
        // A storm older than the ring can show is read as the ring's length; one that ended longer ago is not shown.
        Storm storm=new Storm(true,raining,began,stopped,now,true);
        if(!raining&&now-stopped>RING_TICKS) return Storm.none(now,true);
        return storm;
    }

    /** The slice-uniform stand-in when the ring does not cover the catchment: the slice's mean rate over
     *  {@code [sliceStart, sliceEnd)}, flagged untimed. Rain at or above the begin rate is read as falling since the
     *  slice began, and as stopped at its end once {@code now} is past it. */
    public static Storm uniform(double meanLiquidMm,long sliceStart,long sliceEnd,long now) {
        long span=sliceEnd-sliceStart;
        if(span<=0||now<sliceStart||!Double.isFinite(meanLiquidMm)||meanLiquidMm/span<BEGIN_RATE-EPS) return Storm.none(now,false);
        boolean raining=now<sliceEnd;
        if(!raining&&now-sliceEnd>RING_TICKS) return Storm.none(now,false);
        return new Storm(true,raining,sliceStart,sliceEnd,now,false);
    }

    /** The storm: from the ring when it covers the catchment, else the slice-uniform one. */
    public static Storm storm(List<Step> steps,long now,double sliceMeanLiquidMm,long sliceStart,long sliceEnd) {
        Storm timed=evaluate(steps,now);
        return timed!=null?timed:uniform(sliceMeanLiquidMm,sliceStart,sliceEnd,now);
    }

    /** The model cells of a canyon's catchment: the head's cell and the three either side of it on each axis (49).
     *  On a WRAPPED plane the indices wrap across the seam, so a head within three cells of an edge reads the cells on
     *  the far edge; on a BOUNDED plane cells off the map are left out (the ledger has none there). Returned in
     *  ascending index order, which is the order the ledger's watch set keeps. Plane topologies only: a cube has no
     *  single face to wrap on, and the ledger refuses it. */
    public static int[] catchment(PlanetGrid grid,PlanetConfig config,double headX,double headZ) {
        if(config.topology()==PlanetConfig.Topology.CUBE) return new int[0];
        int n=config.resolution();
        int head=grid.cellAt(headX,headZ),hx=grid.x(head),hz=grid.z(head);
        boolean wrapped=config.topology()==PlanetConfig.Topology.WRAPPED;
        int[] out=new int[CATCHMENT_CELLS];
        int count=0;
        for(int dz=-CATCHMENT_RADIUS;dz<=CATCHMENT_RADIUS;dz++) for(int dx=-CATCHMENT_RADIUS;dx<=CATCHMENT_RADIUS;dx++) {
            int x=hx+dx,z=hz+dz;
            if(wrapped) {x=Math.floorMod(x,n);z=Math.floorMod(z,n);}
            else if(x<0||z<0||x>=n||z>=n) continue;
            out[count++]=z*n+x;
        }
        java.util.Arrays.sort(out,0,count);
        // A wrapped plane narrower than the window (n < 7) would repeat a cell: keep each once.
        int unique=0;
        for(int i=0;i<count;i++) if(i==0||out[i]!=out[i-1]) out[unique++]=out[i];
        return java.util.Arrays.copyOf(out,unique);
    }
}
