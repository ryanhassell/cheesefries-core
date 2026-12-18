package org.realisticworldgen.planet;

import java.util.*;

/** Transaction boundary between persisted backwater authority and an already-loaded server chunk. */
public final class CaveRiverBackwaterRuntimeBoundary {
    public enum Block {AIR,SOURCE_WATER,OTHER}
    public enum Status {UNLOADED,APPLIED,FAILED_ROLLED_BACK}
    public interface LoadedChunk {
        boolean loaded(int chunkX,int chunkZ);
        Block observe(CaveRiverStages.Cell cell);
        boolean compareAndSet(CaveRiverStages.Cell cell,Block expected,Block replacement);
    }
    public record Runtime(CaveRiverBackwaterState.State reservoir,CaveRiverBackwaterOwnership.Snapshot ownership,
                          CaveRiverBackwaterFlowOwnership.Ledger flow) {
        public Runtime {
            if(flow==null||!reservoir.authority().equals(ownership.authority())
                    ||!reservoir.authority().equals(flow.snapshot().authority()))
                throw new IllegalArgumentException("reservoir/ownership authority mismatch");
            for(var set:List.of(flow.snapshot().generatedFlow(),flow.snapshot().externalTombstones()))
                if(!Collections.disjoint(set,ownership.generated())||!Collections.disjoint(set,ownership.playerModified()))
                    throw new IllegalArgumentException("source and flow cells overlap");
        }
        public Runtime(CaveRiverBackwaterState.State reservoir,CaveRiverBackwaterOwnership.Snapshot ownership) {
            this(reservoir,ownership,CaveRiverBackwaterFlowOwnership.Ledger.none(reservoir.authority()));
        }
    }
    public record Persisted(CaveRiverBackwaterState.Saved reservoir,CaveRiverBackwaterOwnership.Saved ownership,
                            CaveRiverBackwaterFlowOwnership.Ledger flow) {
        public Persisted {
            if(reservoir==null||ownership==null||flow==null)throw new IllegalArgumentException("partial backwater state");
        }
    }
    public record Result(Status status,Runtime runtime,int writes,int withheldPlayerCells) {}
    private record Applied(CaveRiverStages.Cell cell,Block before,Block after) {}
    private CaveRiverBackwaterRuntimeBoundary() {}

    public static Runtime empty(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority authority,long tick){return new Runtime(CaveRiverBackwaterState.empty(authority,tick),CaveRiverBackwaterOwnership.empty(body,authority));}
    public static Persisted save(Runtime runtime) {
        return new Persisted(CaveRiverBackwaterState.save(runtime.reservoir),
                CaveRiverBackwaterOwnership.save(runtime.ownership),runtime.flow);
    }
    public static Runtime restore(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority authority,Persisted saved) {
        return restore(body,authority,saved,null);
    }
    public static Runtime restore(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority authority,
                                  Persisted saved,CaveRiverBackwaterFlowOwnership.Graph graph) {
        saved.flow.verify(body,graph);
        return new Runtime(CaveRiverBackwaterState.restore(authority,body,saved.reservoir),
                CaveRiverBackwaterOwnership.restore(body,authority,saved.ownership),saved.flow);
    }
    /** Explicit mutation hook. Call before or immediately after an external block mutation is accepted. */
    public static Runtime playerModified(CaveRiverStages.Body body,Runtime runtime,CaveRiverStages.Cell cell){return new Runtime(runtime.reservoir,CaveRiverBackwaterOwnership.playerModified(body,runtime.ownership,cell),runtime.flow);}

    /** Reconciles one chunk on the server thread. No method on {@code chunk} is called when it is not already loaded.
     * Persistence must replace the old payload only when this returns {@link Status#APPLIED}. */
    public static Result reconcile(CaveRiverStages.Body body,Runtime runtime,int chunkX,int chunkZ,LoadedChunk chunk){
        Objects.requireNonNull(chunk);if(!chunk.loaded(chunkX,chunkZ))return new Result(Status.UNLOADED,runtime,0,0);
        var queried=new HashSet<CaveRiverStages.Cell>(CaveRiverBackwaterOwnership.footprint(body,runtime.reservoir,chunkX,chunkZ));
        for(var cell:runtime.ownership.generated())if(Math.floorDiv(cell.x(),16)==chunkX&&Math.floorDiv(cell.z(),16)==chunkZ)queried.add(cell);
        var observed=new HashMap<CaveRiverStages.Cell,CaveRiverBackwaterOwnership.Observed>();for(var cell:queried)observed.put(cell,ownership(chunk.observe(cell)));
        var plan=CaveRiverBackwaterOwnership.reconcile(body,runtime.reservoir,runtime.ownership,chunkX,chunkZ,observed);var applied=new ArrayList<Applied>();
        for(var action:plan.actions()){
            Block before=action.operation()==CaveRiverBackwaterOwnership.Operation.PLACE_GENERATED_SOURCE?Block.AIR:Block.SOURCE_WATER;
            Block after=before==Block.AIR?Block.SOURCE_WATER:Block.AIR;
            if(!chunk.compareAndSet(action.cell(),before,after)){
                for(int i=applied.size()-1;i>=0;i--){var undo=applied.get(i);if(!chunk.compareAndSet(undo.cell,undo.after,undo.before))throw new IllegalStateException("backwater transaction rollback failed at "+undo.cell);}
                return new Result(Status.FAILED_ROLLED_BACK,runtime,0,plan.withheldPlayerCells());
            }
            applied.add(new Applied(action.cell(),before,after));
        }
        return new Result(Status.APPLIED,new Runtime(runtime.reservoir,plan.next(),runtime.flow),applied.size(),plan.withheldPlayerCells());
    }
    private static CaveRiverBackwaterOwnership.Observed ownership(Block block){return switch(block){case AIR->CaveRiverBackwaterOwnership.Observed.AIR;case SOURCE_WATER->CaveRiverBackwaterOwnership.Observed.SOURCE_WATER;case OTHER->CaveRiverBackwaterOwnership.Observed.OTHER;};}
}
