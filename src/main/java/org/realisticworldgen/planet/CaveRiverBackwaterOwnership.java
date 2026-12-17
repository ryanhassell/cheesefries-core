package org.realisticworldgen.planet;

import java.util.*;

/** Pure partial-chunk ownership for a cave backwater. It never reads or writes a world and never loads a chunk. */
public final class CaveRiverBackwaterOwnership {
    public enum Observed {AIR,SOURCE_WATER,OTHER}
    public enum Operation {PLACE_GENERATED_SOURCE,REMOVE_GENERATED_SOURCE}
    public record Action(Operation operation,CaveRiverStages.Cell cell) {}
    public record Snapshot(CaveRiverBackwaterState.Authority authority,Set<CaveRiverStages.Cell> generated,
                           Set<CaveRiverStages.Cell> playerModified) {
        public Snapshot {Objects.requireNonNull(authority);generated=Set.copyOf(generated);playerModified=Set.copyOf(playerModified);
            if(!Collections.disjoint(generated,playerModified))throw new IllegalArgumentException("generated and player-owned cells overlap");}
    }
    public record Saved(long planetFingerprint,long bodyId,long geometryFingerprint,long clockId,
                        List<CaveRiverStages.Cell> generated,List<CaveRiverStages.Cell> playerModified) {}
    public record Plan(Snapshot next,List<Action> actions,int desiredCells,int withheldPlayerCells) {}
    private static final Comparator<CaveRiverStages.Cell> ORDER=Comparator.comparingInt(CaveRiverStages.Cell::y)
            .thenComparingInt(CaveRiverStages.Cell::x).thenComparingInt(CaveRiverStages.Cell::z);
    private CaveRiverBackwaterOwnership() {}

    public static Snapshot empty(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority authority) {
        validate(body,authority);return new Snapshot(authority,Set.of(),Set.of());
    }
    /** Records an explicit player/world mutation. The cell is never automatically refilled for this authority. */
    public static Snapshot playerModified(CaveRiverStages.Body body,Snapshot held,CaveRiverStages.Cell cell) {
        validateSnapshot(body,held);if(!geometry(body).contains(cell))return held;
        var generated=new HashSet<>(held.generated);generated.remove(cell);var modified=new HashSet<>(held.playerModified);modified.add(cell);
        return new Snapshot(held.authority,generated,modified);
    }
    /** Complete authored layers only. Fractional proxy storage is retained in the hydraulic state, not rounded into
     * disconnected source blocks. The result is partitioned to the supplied already-loaded chunk. */
    public static Set<CaveRiverStages.Cell> footprint(CaveRiverStages.Body body,CaveRiverBackwaterState.State state,int chunkX,int chunkZ) {
        validate(body,state.authority());if(state.storage()>body.capacity())throw new IllegalArgumentException("storage exceeds geometry");
        var out=new TreeSet<>(ORDER);double remaining=state.storage();for(var stage:body.stages()){
            if(remaining+1e-9<stage.cells().size())break;remaining-=stage.cells().size();
            for(var cell:stage.cells())if(Math.floorDiv(cell.x(),16)==chunkX&&Math.floorDiv(cell.z(),16)==chunkZ)out.add(cell);
        }return Set.copyOf(out);
    }
    /** Plans one loaded chunk. The caller must persist {@link Plan#next} only after every returned action succeeds.
     * An observed mismatch is relinquished and tombstoned; only a source block still in {@code generated} may be removed. */
    public static Plan reconcile(CaveRiverStages.Body body,CaveRiverBackwaterState.State state,Snapshot held,
                                 int chunkX,int chunkZ,Map<CaveRiverStages.Cell,Observed> observed) {
        validateSnapshot(body,held);if(!held.authority.equals(state.authority()))throw new IllegalArgumentException("state/ownership authority mismatch");
        var desired=footprint(body,state,chunkX,chunkZ);var generated=new HashSet<>(held.generated);var modified=new HashSet<>(held.playerModified);var actions=new ArrayList<Action>();
        for(var cell:new ArrayList<>(generated))if(inChunk(cell,chunkX,chunkZ)){
            var seen=observation(observed,cell);
            if(seen!=Observed.SOURCE_WATER){generated.remove(cell);modified.add(cell);continue;}
            if(!desired.contains(cell)){actions.add(new Action(Operation.REMOVE_GENERATED_SOURCE,cell));generated.remove(cell);}
        }
        int withheld=0;for(var cell:desired){if(modified.contains(cell)){withheld++;continue;}if(generated.contains(cell))continue;
            var seen=observation(observed,cell);
            if(seen==Observed.AIR){actions.add(new Action(Operation.PLACE_GENERATED_SOURCE,cell));generated.add(cell);}
            else {modified.add(cell);withheld++;}
        }
        actions.sort(Comparator.comparing(Action::cell,ORDER).thenComparing(Action::operation));
        return new Plan(new Snapshot(held.authority,generated,modified),List.copyOf(actions),desired.size(),withheld);
    }
    public static Saved save(Snapshot snapshot){var a=snapshot.authority;return new Saved(a.planetFingerprint(),a.bodyId(),a.geometryFingerprint(),a.clockId(),sorted(snapshot.generated),sorted(snapshot.playerModified));}
    public static Snapshot restore(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority expected,Saved saved){
        var found=new CaveRiverBackwaterState.Authority(saved.planetFingerprint,saved.bodyId,saved.geometryFingerprint,saved.clockId);validate(body,expected);
        if(!expected.equals(found))throw new IllegalArgumentException("ownership save authority mismatch");var all=geometry(body);
        if(!all.containsAll(saved.generated)||!all.containsAll(saved.playerModified))throw new IllegalArgumentException("ownership save left staged geometry");
        return new Snapshot(found,Set.copyOf(saved.generated),Set.copyOf(saved.playerModified));
    }
    private static List<CaveRiverStages.Cell> sorted(Collection<CaveRiverStages.Cell> cells){return cells.stream().sorted(ORDER).toList();}
    private static Observed observation(Map<CaveRiverStages.Cell,Observed> observed,CaveRiverStages.Cell cell){var found=observed.get(cell);if(found==null)throw new IllegalArgumentException("missing observation for "+cell);return found;}
    private static Set<CaveRiverStages.Cell> geometry(CaveRiverStages.Body body){var out=new HashSet<CaveRiverStages.Cell>();for(var stage:body.stages())out.addAll(stage.cells());return out;}
    private static boolean inChunk(CaveRiverStages.Cell c,int x,int z){return Math.floorDiv(c.x(),16)==x&&Math.floorDiv(c.z(),16)==z;}
    private static void validateSnapshot(CaveRiverStages.Body body,Snapshot snapshot){validate(body,snapshot.authority);var all=geometry(body);if(!all.containsAll(snapshot.generated)||!all.containsAll(snapshot.playerModified))throw new IllegalArgumentException("ownership snapshot left staged geometry");}
    private static void validate(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority authority){Objects.requireNonNull(body);Objects.requireNonNull(authority);if(authority.bodyId()!=body.id()||authority.geometryFingerprint()!=CaveRiverBackwaterState.geometryFingerprint(body))throw new IllegalArgumentException("ownership authority mismatch");}
}
