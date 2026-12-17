package org.realisticworldgen.planet;

import java.util.*;

/** Pure loaded-cell ownership decision for {@link SurfaceRiverStage}; it describes edits but never performs them. */
public final class SurfaceRiverStageOwnership {
    private SurfaceRiverStageOwnership() {}
    public enum Kind {AIR,REPLACEABLE,SOLID,NATURAL_SOURCE,GENERATED_SOURCE,PLAYER_EDIT}
    public enum Refusal {PLAYER_EDIT,NO_SUPPORT,OCCUPIED,INCOMPLETE_LAYER,BLOCKED_LOWER_LAYER}
    public interface Survey {Kind at(SurfaceRiverStage.Cell cell);}
    public record State(long geometryFingerprint,Set<SurfaceRiverStage.Cell> generated,Set<SurfaceRiverStage.Cell> playerModified) {
        public State {generated=Set.copyOf(generated);playerModified=Set.copyOf(playerModified);}
        public static State empty(long fingerprint){return new State(fingerprint,Set.of(),Set.of());}
    }
    public record Plan(State next,Set<SurfaceRiverStage.Cell> add,Set<SurfaceRiverStage.Cell> remove,
                       Map<SurfaceRiverStage.Cell,Refusal> refused) {}

    public static Plan plan(SurfaceRiverStage.Snapshot desired,State saved,Survey survey) {
        Objects.requireNonNull(desired);Objects.requireNonNull(saved);Objects.requireNonNull(survey);
        if(saved.geometryFingerprint()!=desired.geometryFingerprint())throw new IllegalArgumentException("stage ownership authority changed");
        var generated=new TreeSet<>(saved.generated());var modified=new TreeSet<>(saved.playerModified());var add=new TreeSet<SurfaceRiverStage.Cell>();var remove=new TreeSet<SurfaceRiverStage.Cell>();var refused=new TreeMap<SurfaceRiverStage.Cell,Refusal>();var observed=new HashMap<SurfaceRiverStage.Cell,Kind>();
        for(var old:new ArrayList<>(generated)) if(!desired.sourceCells().contains(old)) {
            Kind actual=observed.computeIfAbsent(old,survey::at);if(actual==Kind.GENERATED_SOURCE){remove.add(old);generated.remove(old);}else{modified.add(old);generated.remove(old);refused.put(old,Refusal.PLAYER_EDIT);}
        }
        for(var old:new ArrayList<>(generated)) if(desired.sourceCells().contains(old)) {
            Kind actual=observed.computeIfAbsent(old,survey::at);
            if(actual==Kind.NATURAL_SOURCE)generated.remove(old);
            else if(actual!=Kind.GENERATED_SOURCE){generated.remove(old);modified.add(old);refused.put(old,Refusal.PLAYER_EDIT);}
        }
        var wet=new TreeSet<SurfaceRiverStage.Cell>();
        for(int layerIndex=0;layerIndex<desired.layers().size();layerIndex++) {
            var layer=desired.layers().get(layerIndex);
            var layerAdds=new TreeSet<SurfaceRiverStage.Cell>();boolean valid=true;
            for(var cell:layer.cells()) {
                Kind actual=observed.computeIfAbsent(cell,survey::at);
                if(modified.contains(cell)||actual==Kind.PLAYER_EDIT){modified.add(cell);refused.put(cell,Refusal.PLAYER_EDIT);valid=false;continue;}
                boolean owned=generated.contains(cell);
                if(owned&&actual!=Kind.GENERATED_SOURCE){refused.put(cell,Refusal.PLAYER_EDIT);valid=false;continue;}
                if(!owned&&actual!=Kind.NATURAL_SOURCE&&actual!=Kind.AIR&&actual!=Kind.REPLACEABLE){refused.put(cell,Refusal.OCCUPIED);valid=false;continue;}
                var below=new SurfaceRiverStage.Cell(cell.x(),cell.y()-1,cell.z());Kind support=wet.contains(below)?Kind.GENERATED_SOURCE:observed.computeIfAbsent(below,survey::at);
                if(support!=Kind.SOLID&&support!=Kind.NATURAL_SOURCE&&support!=Kind.GENERATED_SOURCE){refused.put(cell,Refusal.NO_SUPPORT);valid=false;continue;}
                if(!owned&&actual!=Kind.NATURAL_SOURCE)layerAdds.add(cell);
            }
            if(!valid){
                for(int blocked=layerIndex;blocked<desired.layers().size();blocked++)for(var cell:desired.layers().get(blocked).cells()) {
                    refused.putIfAbsent(cell,blocked==layerIndex?Refusal.INCOMPLETE_LAYER:Refusal.BLOCKED_LOWER_LAYER);
                    if(!generated.contains(cell))continue;
                    Kind actual=observed.computeIfAbsent(cell,survey::at);generated.remove(cell);
                    if(actual==Kind.GENERATED_SOURCE)remove.add(cell);
                    else if(actual!=Kind.NATURAL_SOURCE)modified.add(cell);
                }
                break;
            }
            add.addAll(layerAdds);generated.addAll(layerAdds);wet.addAll(layer.cells());
        }
        return new Plan(new State(saved.geometryFingerprint(),generated,modified),Set.copyOf(add),Set.copyOf(remove),Map.copyOf(refused));
    }
}
