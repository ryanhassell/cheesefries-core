package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The planet's routed surface channels converted into conserved block-volume controls.
 *
 * <p>The drainage accumulation is a relative precipitation-weighted discharge, not measured m³/s. One unit is
 * calibrated to {@link RiverCurrents#DISCHARGE_UNIT} block volumes per game tick. Each channel cell receives only the
 * part of that discharge not already delivered by upstream channel cells. Unchannelled runoff enters locally. Water
 * leaving the last represented channel is an explicit exported volume, including lake and sea outlets.</p> */
public final class SurfaceRiverFlowModel {
    private static final long NO_RUNOFF_REACH=-1,UNKNOWN_RUNOFF_REACH=-2;
    private final RiverVolumeRouter router;
    private final Map<Long,Double> localInflow;
    private final long[] runoffOwner;
    private final long fingerprint;

    private SurfaceRiverFlowModel(RiverVolumeRouter router,Map<Long,Double> localInflow,long[] runoffOwner,long fingerprint) {
        this.router=router;this.localInflow=Map.copyOf(localInflow);this.runoffOwner=runoffOwner;this.fingerprint=fingerprint;
    }

    private static final org.slf4j.Logger LOGGER=org.slf4j.LoggerFactory.getLogger(SurfaceRiverFlowModel.class);

    /**
     * Returns null for unsupported cube topology, a planet with no routed surface channel, or a channel graph above
     * {@link RiverVolumeRouter#MAX_REACHES}. The last case is logged here, once per call; callers cache the result per
     * level, so river routing stays disabled for that level without retrying or throwing on every server tick.
     */
    public static SurfaceRiverFlowModel of(PlanetModel model) {
        return of(model,RiverVolumeRouter.MAX_REACHES,LOGGER::warn);
    }

    /** {@link #of(PlanetModel)} with an explicit reach ceiling and warning sink, for tests. */
    static SurfaceRiverFlowModel of(PlanetModel model,int ceiling,java.util.function.Consumer<String> warn) {
        try {
            return build(model,ceiling);
        } catch(RiverVolumeRouter.GraphTooLargeException tooLarge) {
            warn.accept("Surface-river routing disabled for this level until restart: "+tooLarge.count()
                    +" channel reaches exceed the ceiling of "+tooLarge.ceiling());
            return null;
        }
    }

    private static SurfaceRiverFlowModel build(PlanetModel model,int ceiling) {
        if(model.config.topology()==PlanetConfig.Topology.CUBE)return null;
        int count=model.grid.count;
        var ids=new ArrayList<Integer>();
        for(int cell=0;cell<count;cell++)if(model.rivers.contains(cell))ids.add(cell);
        if(ids.isEmpty())return null;
        if(ids.size()>ceiling)throw new RiverVolumeRouter.GraphTooLargeException(ids.size(),ceiling);
        var next=new int[ids.size()];
        var discharge=new double[ids.size()];
        var channelIndex=new int[count];java.util.Arrays.fill(channelIndex,-1);
        for(int i=0;i<ids.size();i++)channelIndex[ids.get(i)]=i;
        for(int i=0;i<ids.size();i++) {
            int cell=ids.get(i),down=model.drainage.downstream(cell),steps=0;
            while(down>=0&&!model.drainage.closed(down)&&channelIndex[down]<0&&steps++<count)
                down=model.drainage.downstream(down);
            if(steps>=count)throw new IllegalStateException("Surface drainage did not reach an outlet");
            next[i]=down>=0&&!model.drainage.closed(down)&&channelIndex[down]>=0?down:-1;
            discharge[i]=Math.max(0,model.drainage.accumulation(cell))*RiverCurrents.DISCHARGE_UNIT;
        }
        double[] incoming=new double[ids.size()];
        for(int i=0;i<ids.size();i++)if(next[i]>=0)incoming[channelIndex[next[i]]]+=discharge[i];
        var reaches=new ArrayList<RiverVolumeRouter.Reach>(ids.size());
        var forcing=new LinkedHashMap<Long,Double>(ids.size());
        long hash=0xcbf29ce484222325L;
        for(int i=0;i<ids.size();i++) {
            int cell=ids.get(i);
            double width=Math.max(.5,model.rivers.width(cell));
            double depth=Math.max(.5,model.rivers.depthLimit(cell));
            double length=Math.max(1,model.rivers.reachLength(cell));
            double area=2*width*depth;
            double capacity=Math.max(area*length,discharge[i]*RiverVolumeRouter.STEP_TICKS);
            // Accumulation is additive on the drainage tree. A negative remainder indicates a broken routing
            // ownership assumption and must be repaired rather than silently throwing tributary water away.
            double local=discharge[i]-incoming[i];
            if(local< -Math.max(1e-6,discharge[i]*1e-4))
                throw new IllegalStateException("Surface river receives more upstream discharge than its drainage budget at "+cell);
            local=Math.max(0,local);
            long down=next[i]<0?RiverVolumeRouter.EXPORT:next[i];
            reaches.add(new RiverVolumeRouter.Reach(cell,down,capacity,discharge[i]));
            forcing.put((long)cell,local);
            hash=(hash^cell)*0x100000001b3L;
            hash=(hash^down)*0x100000001b3L;
            hash=(hash^Double.doubleToLongBits(capacity))*0x100000001b3L;
            hash=(hash^Double.doubleToLongBits(discharge[i]))*0x100000001b3L;
        }
        // Every model cell owns exactly one local runoff rate. Assign it to the first represented channel downstream;
        // cells that close internally or leave the model without meeting a channel remain outside this graph.
        long[] owner=new long[count];java.util.Arrays.fill(owner,UNKNOWN_RUNOFF_REACH);
        // floodOrder is downstream-first, so a non-channel cell can reuse its already-resolved downstream owner.
        for(int cell:model.drainage.floodOrder()) {
            if(channelIndex[cell]>=0)owner[cell]=cell;
            else if(model.drainage.closed(cell))owner[cell]=NO_RUNOFF_REACH;
            else {
                int down=model.drainage.downstream(cell);
                owner[cell]=down<0?NO_RUNOFF_REACH:owner[down];
                if(owner[cell]==UNKNOWN_RUNOFF_REACH)
                    throw new IllegalStateException("Surface runoff order does not resolve downstream ownership");
            }
        }
        return new SurfaceRiverFlowModel(new RiverVolumeRouter(reaches),forcing,owner,hash);
    }

    public RiverVolumeRouter router(){return router;}
    public Map<Long,Double> localInflow(){return localInflow;}
    public long fingerprint(){return fingerprint;}

    /**
     * Conservatively aggregates a complete local effective-runoff field into this graph's reaches. The returned map is
     * complete and immutable, ready for {@link RiverVolumeRouter#advance}; callers split advances at forcing boundaries.
     */
    public Map<Long,Double> localInflow(SurfaceRiverRunoffForcing forcing) {
        if(forcing==null||forcing.cellCount()!=runoffOwner.length)
            throw new IllegalArgumentException("surface-runoff forcing does not match planet grid");
        var rates=new LinkedHashMap<Long,Double>();
        for(var reach:router.reaches())rates.put(reach.id(),0.0);
        for(int cell=0;cell<runoffOwner.length;cell++) {
            long reach=runoffOwner[cell];double rate=forcing.rate(cell);
            if(reach!=NO_RUNOFF_REACH)rates.put(reach,rates.get(reach)+rate);
        }
        return Map.copyOf(rates);
    }

    /** Advances exactly one forcing interval, preventing a changing local field from being applied across the wrong clock span. */
    public RiverVolumeRouter.Result advance(RiverVolumeRouter.Snapshot initial,SurfaceRiverRunoffForcing forcing) {
        if(initial==null||forcing==null||initial.tick()!=forcing.fromTickInclusive())
            throw new IllegalArgumentException("surface runoff does not start at the persisted river boundary");
        return router.advance(initial,forcing.toTickExclusive(),localInflow(forcing));
    }

    /** Explicit planner opt-in for one constant forcing and surveyed bank. No block publication or saved-data side effects. */
    public SurfaceRiverFloodplain.Step advance(SurfaceRiverFloodplain plan,SurfaceRiverFloodplain.State initial,
            SurfaceRiverRunoffForcing forcing,Map<SurfaceRiverStage.Cell,SurfaceRiverStageOwnership.Kind> survey) {
        if(plan==null||initial==null||forcing==null||initial.channel().tick()!=forcing.fromTickInclusive()
                ||!router.reaches().equals(initial.graph()))
            throw new IllegalArgumentException("surface runoff differs from floodplain boundary");
        return plan.route(initial,forcing.toTickExclusive(),localInflow(forcing),survey);
    }

    /** A full generated channel already contains water; start the Eulerian volume ledger at its physical capacity. */
    public RiverVolumeRouter.Snapshot initial(long canonicalTick) {
        var volumes=new LinkedHashMap<Long,Double>();
        for(var reach:router.reaches())volumes.put(reach.id(),reach.capacity());
        return router.restore(new RiverVolumeRouter.Snapshot(canonicalTick,volumes));
    }
}
