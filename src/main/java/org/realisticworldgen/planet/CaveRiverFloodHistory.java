package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Immutable source-time forcing for a cave-river reach.
 *
 * <p>Intervals are already expressed as the dimensionless {@code excessFlow} accepted by
 * {@link CaveRiverFloodRouting#advance}; this class deliberately supplies no rain calibration. It shifts source
 * intervals by the reach's existing travel lag, partitions wet and dry time without overlap, and delegates every
 * interval exactly once to the conservative router.</p>
 */
public final class CaveRiverFloodHistory {
    private CaveRiverFloodHistory() {}

    /** A half-open, strictly positive source-time interval, suitable for direct saved-record reconstruction. */
    public record Interval(long startTick,long endTick,double excessFlow) {
        public Interval {
            if(startTick<0||endTick<=startTick||!Double.isFinite(excessFlow)||excessFlow<=0)
                throw new IllegalArgumentException("invalid cave-river forcing interval");
        }
    }

    /** Chronological, non-overlapping source intervals. Touching intervals are permitted. */
    public record History(List<Interval> intervals) {
        public History {
            intervals=List.copyOf(intervals);
            long end=-1;
            for(var interval:intervals) {
                if(interval==null||interval.startTick()<end)
                    throw new IllegalArgumentException("overlapping or unordered cave-river forcing history");
                end=interval.endTick();
            }
        }
    }

    /** Advances across all delayed forcing and intervening dry gaps in {@code [fromTick,toTick)}. */
    public static CaveRiverFloodRouting.Result advance(CaveRiverFloodRouting.Reach reach,
                                                        CaveRiverFloodRouting.State initial,
                                                        History history,long fromTick,long toTick) {
        if(reach==null||initial==null||history==null||fromTick<0||toTick<fromTick)
            throw new IllegalArgumentException("invalid cave-river history advance");
        if(initial.storage()>reach.capacity())throw new IllegalArgumentException("storage exceeds routed capacity");
        if(fromTick==toTick)return new CaveRiverFloodRouting.Result(initial.storage(),0,0,0,0);

        var boundaries=new TreeSet<Long>();boundaries.add(fromTick);boundaries.add(toTick);
        var arrivals=new ArrayList<Arrived>();
        for(var interval:history.intervals()) {
            long start=Math.addExact(interval.startTick(),reach.lagTicks());
            long end=Math.addExact(interval.endTick(),reach.lagTicks());
            if(start>=toTick||end<=fromTick)continue;
            arrivals.add(new Arrived(interval,start,end));
            boundaries.add(Math.max(fromTick,start));boundaries.add(Math.min(toTick,end));
        }

        var points=new ArrayList<>(boundaries);
        double storage=initial.storage(),inflow=0,outflow=0,exported=0;
        for(int i=0;i+1<points.size();i++) {
            long start=points.get(i),end=points.get(i+1);if(end<=start)continue;
            Interval forcing=null;
            for(var arrived:arrivals)if(start>=arrived.start&&start<arrived.end){forcing=arrived.source;break;}
            long dryAt=Math.min(end,Long.MAX_VALUE-reach.lagTicks());
            var result=forcing==null
                    ?CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(storage),start,end,dryAt,dryAt,0)
                    :CaveRiverFloodRouting.advance(reach,new CaveRiverFloodRouting.State(storage),start,end,
                            forcing.startTick(),forcing.endTick(),forcing.excessFlow());
            storage=result.storage();inflow+=result.inflow();outflow+=result.outflow();exported+=result.exported();
        }
        double balance=storage-(initial.storage()+inflow-outflow-exported);
        return new CaveRiverFloodRouting.Result(storage,inflow,outflow,exported,balance);
    }

    private record Arrived(Interval source,long start,long end) {}
}
