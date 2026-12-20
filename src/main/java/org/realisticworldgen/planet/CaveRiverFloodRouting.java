package org.realisticworldgen.planet;

import java.util.*;

/**
 * Pure event routing for an open cave-river reach. It changes no blocks and owns no runtime state.
 *
 * <p>The existing CaveRivers discharge is a relative catchment-flow proxy, not m3/s. This model consistently converts
 * one proxy unit to {@value #VOLUME_PER_PROXY_TICK} floodable block volumes per tick. The conversion is deliberately a
 * gameplay time scale, not a claim about real units. Storage is measured by an exact, externally validated sequence of
 * floodable voxel layers. The named downstream control supplies an exact open throat area for each layer.</p>
 */
public final class CaveRiverFloodRouting {
    public enum ControlKind {HEAD_STEP,DAYLIGHT_OUTLET}
    public record Control(ControlKind kind,int x,int y,int z,long receiverRiverId,boolean exterior,List<Integer> throatArea) {
        public Control {
            if(kind==null||throatArea==null)throw new IllegalArgumentException("missing outlet authority");
            throatArea=List.copyOf(throatArea);
            if(throatArea.size()<2||throatArea.stream().anyMatch(a->a==null||a<=0))throw new IllegalArgumentException("empty outlet throat");
            for(int i=1;i<throatArea.size();i++)if(throatArea.get(i)<throatArea.get(i-1))throw new IllegalArgumentException("outlet throat narrows with stage");
        }
    }
    public record Reach(long id,long riverId,int headCell,double downstreamArc,double upstreamArc,double discharge,int lagTicks,
                        List<Integer> layerVolume,Control outlet) {
        public Reach {
            if(layerVolume==null||outlet==null)throw new IllegalArgumentException("missing routed reach geometry");
            layerVolume=List.copyOf(layerVolume);long capacity=0;
            for(var volume:layerVolume){if(volume==null||volume<=0)throw new IllegalArgumentException("invalid routed layer");capacity+=volume;if(capacity>Integer.MAX_VALUE)throw new IllegalArgumentException("routed capacity overflows integer storage");}
            if(headCell<0||!Double.isFinite(downstreamArc)||!Double.isFinite(upstreamArc)||!(upstreamArc>downstreamArc)
                    ||!Double.isFinite(discharge)||discharge<=0||lagTicks<0||layerVolume.isEmpty()
                    ||outlet.throatArea.size()!=layerVolume.size()+1||(!outlet.exterior&&outlet.receiverRiverId!=riverId))
                throw new IllegalArgumentException("invalid routed reach");
        }
        public int capacity(){int capacity=0;for(int volume:layerVolume)capacity=Math.addExact(capacity,volume);return capacity;}
    }
    public record State(double storage) {public State {if(!Double.isFinite(storage)||storage<0)throw new IllegalArgumentException("invalid storage");}}
    /** Fluxes are totals for this returned interval, not persisted cumulative counters. Export must enter the named control. */
    public record Result(double storage,double inflow,double outflow,double exported,double balanceError) {}
    public static final double VOLUME_PER_PROXY_TICK=1.0/2400.0;
    private static final int MAX_STEP_TICKS=20;
    private CaveRiverFloodRouting() {}

    /** Advances one reach with positivity-preserving implicit substeps and reports overflow rather than deleting it.
     * {@code excessFlow} is a nonnegative multiplier above baseline routed flow, supplied by a future catchment
     * hydrograph (1 means storm inflow is twice baseline); this class does not invent rainfall-to-runoff calibration. */
    public static Result advance(Reach reach,State initial,long fromTick,long toTick,long stormStart,long stormEnd,double excessFlow) {
        if(reach==null||initial==null||fromTick<0||toTick<fromTick||stormStart<0||stormEnd<-1
                ||stormEnd!=-1&&stormEnd<stormStart||!Double.isFinite(excessFlow)||excessFlow<0
                ||initial.storage>reach.capacity())throw new IllegalArgumentException("invalid routing input");
        double storage=initial.storage,inVolume=0,outVolume=0,exported=0,initialStorage=storage;
        long arrival=addTime(stormStart,reach.lagTicks);
        long departure=stormEnd==-1?Long.MAX_VALUE:addTime(stormEnd,reach.lagTicks);
        long at=fromTick;
        while(at<toTick) {
            long nextTick=Math.min(toTick,nextLattice(at));
            if(arrival>at&&arrival<nextTick)nextTick=arrival;
            if(departure>at&&departure<nextTick)nextTick=departure;
            long dt=nextTick-at;
            // Both event edges split steps, so the left endpoint determines the entire
            // half-open interval. A floating midpoint can round onto the wrong edge.
            double storm=at>=arrival&&at<departure?excessFlow:0;
            double base=reach.discharge*VOLUME_PER_PROXY_TICK;
            double incoming=base*(1+storm)*dt,available=storage+incoming;
            double leaving,spill;
            // At baseline the exact solution is zero storage. Bisecting this boundary
            // otherwise leaves a positive half-step that marks the whole first layer wet.
            if(available<=base*dt) {
                storage=0;leaving=available;spill=0;
            } else {
                double capacity=reach.capacity(),maximumOut=rating(reach,capacity)*dt;
                if(available>=capacity+maximumOut) {
                    storage=capacity;leaving=maximumOut;spill=available-storage-leaving;
                } else {
                    double lo=0,hi=Math.min(capacity,available);
                    for(int i=0;i<48;i++) {
                        double mid=(lo+hi)*.5;
                        if(mid+rating(reach,mid)*dt<available)lo=mid;else hi=mid;
                    }
                    // If the dry root remains inside the final bracket during drainage,
                    // pass the unresolved residue through the outlet.
                    storage=storm==0&&lo==0?0:(lo+hi)*.5;
                    leaving=available-storage;spill=0;
                }
            }
            inVolume+=incoming;outVolume+=leaving;exported+=spill;at=nextTick;}
        double expected=initialStorage+inVolume-outVolume-exported;return new Result(storage,inVolume,outVolume,exported,storage-expected);
    }
    /** The next global integration boundary. Event edges may split this interval, but caller activation time does not
     *  move the ordinary twenty-tick lattice. Saturation only matters at the end of the signed tick range. */
    private static long nextLattice(long tick) {long remainder=Math.floorMod(tick,MAX_STEP_TICKS),delta=MAX_STEP_TICKS-remainder;return tick>Long.MAX_VALUE-delta?Long.MAX_VALUE:tick+delta;}
    /** Relative rating curve: baseline in/out balance at empty event storage; exact throat area controls rising outflow. */
    public static double rating(Reach reach,double storage) {
        if(reach==null||!Double.isFinite(storage)||storage<0||storage>reach.capacity())
            throw new IllegalArgumentException("invalid rating storage");
        double base=reach.discharge*VOLUME_PER_PROXY_TICK;
        if(storage<=0)return base;
        double left=storage,head=0,area=reach.outlet.throatArea.getFirst();
        for(int i=0;i<reach.layerVolume.size();i++) {
            int volume=reach.layerVolume.get(i);
            int a0=reach.outlet.throatArea.get(i),a1=reach.outlet.throatArea.get(i+1);
            // Resolve a partial layer before subtracting. Subtracting (left/volume)*volume can leave
            // positive rounding residue and incorrectly promote almost-empty storage to the next layer.
            if(left<=volume) {
                double part=left/volume;
                head=i+part;area=a0+(a1-a0)*part;
                break;
            }
            left-=volume;head=i+1;area=a1;
        }
        return base*(1+area/reach.outlet.throatArea.getFirst()*Math.sqrt(head));
    }
    private static long addTime(long tick,int lag){try{return Math.addExact(tick,lag);}catch(ArithmeticException e){throw new IllegalArgumentException("routing time overflows",e);}}
}
