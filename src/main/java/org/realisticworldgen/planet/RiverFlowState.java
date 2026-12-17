package org.realisticworldgen.planet;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable snapshot of the live river flow, published by the server at every slice install and every 200-tick commit.
 * This is the frozen read interface RIVER-LIFE builds on: {@code scale} is the dimensionless discharge ratio
 * Q/Q_base of a reach (never negative; a reach the state does not know reads 1.0, "as generated", never 0), and
 * {@code outflowBlocksPerTick} is the mean outflow of the reach over the last routed interval in block volumes per
 * game tick (0 for a reach the state does not know). {@code revision} is the client-visible current revision (it
 * changes at most once per 1,280 ticks); {@code weatherTick} is the river cursor the state was published at.
 */
public record RiverFlowState(long revision,long weatherTick,long graphFingerprint,
                             Map<Long,Double> scales,Map<Long,Double> outflows) {
    /** The state before the first commit: no reach is known, so every reach reads scale 1.0. */
    public static final RiverFlowState EMPTY=new RiverFlowState(0,0,0,Map.of(),Map.of());

    public RiverFlowState {
        if(revision<0||weatherTick<0||scales==null||outflows==null)throw new IllegalArgumentException("invalid river flow state");
        scales=copy(scales,"scale");outflows=copy(outflows,"outflow");
    }

    private static Map<Long,Double> copy(Map<Long,Double> source,String what) {
        var copy=new LinkedHashMap<Long,Double>();
        for(var entry:source.entrySet()) {
            Double value=entry.getValue();
            if(entry.getKey()==null||value==null||!Double.isFinite(value)||value<0)
                throw new IllegalArgumentException("river flow "+what+" must be finite and never negative");
            copy.put(entry.getKey(),value);
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Discharge ratio Q/Q_base of a reach; 1.0 for a reach this state does not carry. */
    public double scale(long reach){Double value=scales.get(reach);return value==null?1.0:value;}

    /** Mean outflow of a reach in block volumes per game tick over the last routed interval; 0 when unknown. */
    public double outflowBlocksPerTick(long reach){Double value=outflows.get(reach);return value==null?0.0:value;}

    public boolean knowsReach(long reach){return scales.containsKey(reach);}
}
