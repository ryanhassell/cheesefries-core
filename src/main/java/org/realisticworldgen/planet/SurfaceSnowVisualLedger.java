package org.realisticworldgen.planet;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Pure ownership ledger for sparse, weather-owned samples of a cell's mean snow depth. */
public final class SurfaceSnowVisualLedger {
    public static final double METRES_PER_VISUAL_LAYER=.125;

    public record State(Map<Long,Integer> layers) {
        public State {
            if(layers==null)throw new IllegalArgumentException("missing visual snow ownership");
            var copy=new LinkedHashMap<Long,Integer>();
            layers.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e->{
                Long p=e.getKey();Integer n=e.getValue();
                if(p==null||n==null||n<1||n>8||copy.putIfAbsent(p,n)!=null)
                    throw new IllegalArgumentException("invalid visual snow ownership");
            });
            layers=Collections.unmodifiableMap(copy);
        }
    }
    private SurfaceSnowVisualLedger() {}

    /** Converts cell-average SWE depth to the layer count drawn at every sampled column. */
    public static int layersFor(SurfaceSnowBudget.State snow) {
        if(snow==null)throw new IllegalArgumentException("missing surface snow");
        return Math.min(8,(int)Math.floor((depthMetresFor(snow)+1e-12)/METRES_PER_VISUAL_LAYER));
    }

    /** Converts kg/m2 of SWE (numerically mm) through the persisted kg/m3 bulk density. */
    public static double depthMetresFor(SurfaceSnowBudget.State snow) {
        if(snow==null)throw new IllegalArgumentException("missing surface snow");
        return snow.storedSweMm()/snow.bulkDensityKgM3();
    }

    /** Adds one owned sample at the cell's current depth. Marker count does not debit the cell-average SWE. */
    public static State add(State before,long position,SurfaceSnowBudget.State snow) {
        if(before==null)throw new IllegalArgumentException("missing visual snow ownership");
        int layers=layersFor(snow);if(layers==0)return before;
        if(before.layers().getOrDefault(position,0)==layers)return before;
        var copy=new LinkedHashMap<>(before.layers());copy.put(position,layers);return new State(copy);
    }

    /** Releases ownership for the complete sampled marker without changing physical SWE. */
    public static State remove(State before,long position) {
        if(before==null)throw new IllegalArgumentException("missing visual snow ownership");
        if(!before.layers().containsKey(position))return before;
        var copy=new LinkedHashMap<>(before.layers());copy.remove(position);return new State(copy);
    }

    /** Applies current cell depth to every owned sample; melt therefore changes every marker together. */
    public static State projectDepth(State owned,SurfaceSnowBudget.State snow) {
        if(owned==null)throw new IllegalArgumentException("missing visual snow ownership");
        int layers=layersFor(snow);if(layers==0)return new State(Map.of());
        var projected=new LinkedHashMap<Long,Integer>();owned.layers().keySet().forEach(p->projected.put(p,layers));
        return new State(projected);
    }

    /** Drops missing dedicated blocks and projects all surviving owned samples to current cell depth. */
    public static State reconcile(State saved,Map<Long,Integer> observedDedicatedLayers,SurfaceSnowBudget.State snow) {
        if(saved==null)throw new IllegalArgumentException("missing visual snow ownership");
        var observed=new State(observedDedicatedLayers);int layers=layersFor(snow);
        if(layers==0)return new State(Map.of());
        var kept=new LinkedHashMap<Long,Integer>();
        saved.layers().keySet().stream().filter(observed.layers()::containsKey).sorted().forEach(p->kept.put(p,layers));
        return new State(kept);
    }
}
